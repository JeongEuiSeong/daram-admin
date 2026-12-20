import React, { useCallback, useEffect, useRef, useState } from 'react';
import { AlertTriangle, Check, Copy, Plus } from 'lucide-react';
import { IssuedMcpKey, McpKeyIssueRequest, McpKeyView, Project } from '../types';
import { fetchMyMcpKeys, fetchProjects, revokeMyMcpKey } from '../api/client';
import { Button } from './Button';

/** 서버 기본 상한(daram.mcp.max-active-keys)과 같은 값. 최종 판정은 서버가 한다. */
const MAX_ACTIVE_KEYS = 5;
const MAX_NAME_LENGTH = 60;
const EXPIRY_OPTIONS = [7, 30, 90];
const DEFAULT_EXPIRY_DAYS = 30;

const errorBoxClass = 'text-xs text-rose-600 bg-rose-50 border border-rose-200 rounded-lg px-3 py-2';

const messageOf = (e: unknown, fallback: string) => (e instanceof Error ? e.message : fallback);
const formatDate = (iso: string) => new Date(iso).toLocaleDateString('ko-KR');
const formatDateTime = (iso: string) => new Date(iso).toLocaleString('ko-KR');

type KeyState = 'usable' | 'expired' | 'revoked';

/** 서버의 status 는 저장된 값이라 만료를 반영하지 않는다. 만료는 expiresAt 으로 판단한다. */
const stateOf = (key: McpKeyView): KeyState => {
  if (key.status !== 'ACTIVE') return 'revoked';
  return new Date(key.expiresAt).getTime() <= Date.now() ? 'expired' : 'usable';
};

const STATE_BADGE: Record<KeyState, { label: string; className: string }> = {
  usable: { label: '사용 중', className: 'bg-emerald-50 text-emerald-700 border-emerald-200' },
  expired: { label: '만료됨', className: 'bg-amber-50 text-amber-700 border-amber-200' },
  revoked: { label: '폐기됨', className: 'bg-slate-100 text-slate-500 border-slate-200' },
};

interface McpKeyListProps {
  load: () => Promise<McpKeyView[]>;
  revoke: (keyId: number) => Promise<void>;
  onRevoked?: () => void;
  /** 목록 위 제목 줄 오른쪽에 놓을 버튼. 쓸 수 있는 키 수를 받아 그린다. */
  action?: (usableCount: number) => React.ReactNode;
}

/** MCP 키 목록과 폐기. 내 정보와 사용자 관리가 함께 쓴다. 원문 키는 다루지 않는다. */
export const McpKeyList: React.FC<McpKeyListProps> = ({ load, revoke, onRevoked, action }) => {
  const [keys, setKeys] = useState<McpKeyView[] | null>(null);
  const [loadError, setLoadError] = useState<string | null>(null);
  const [revokeError, setRevokeError] = useState<string | null>(null);
  const [revokingId, setRevokingId] = useState<number | null>(null);

  const reload = useCallback(async () => {
    setLoadError(null);
    setKeys(null);
    try {
      setKeys(await load());
    } catch (e) {
      setLoadError(messageOf(e, 'MCP 키 목록을 불러오지 못했습니다.'));
    }
  }, [load]);

  useEffect(() => { reload(); }, [reload]);

  const handleRevoke = async (key: McpKeyView) => {
    if (revokingId !== null) return;
    if (!window.confirm(`'${key.name}' 키를 폐기할까요?\n이 키를 쓰는 프로그램은 바로 접속할 수 없게 되며, 되돌릴 수 없습니다.`)) return;
    setRevokeError(null);
    setRevokingId(key.id);
    try {
      await revoke(key.id);
      onRevoked?.();
      await reload();
    } catch (e) {
      setRevokeError(messageOf(e, 'MCP 키를 폐기하지 못했습니다.'));
    } finally {
      setRevokingId(null);
    }
  };

  if (loadError) {
    return (
      <div role="alert" className={`${errorBoxClass} flex items-center justify-between gap-2`}>
        <span>{loadError}</span>
        <Button size="sm" onClick={reload}>다시 시도</Button>
      </div>
    );
  }
  if (!keys) return <p role="status" className="text-xs text-slate-500">MCP 키를 불러오는 중...</p>;

  const usableCount = keys.filter((k) => stateOf(k) === 'usable').length;

  return (
    <div className="space-y-3">
      <div className="flex items-center justify-between gap-2">
        <p className="text-xs font-bold text-slate-700">활성 키 {usableCount} / {MAX_ACTIVE_KEYS}</p>
        {action?.(usableCount)}
      </div>
      {revokeError && <p role="alert" className={errorBoxClass}>{revokeError}</p>}
      {keys.length === 0 ? (
        <p className="text-xs text-slate-500 py-4 text-center">발급한 MCP 키가 없습니다.</p>
      ) : (
        <ul tabIndex={0} aria-label="MCP 키 목록"
          className="border border-slate-200 rounded-xl divide-y divide-slate-100 max-h-72 overflow-y-auto">
          {keys.map((key) => {
            const state = stateOf(key);
            const badge = STATE_BADGE[state];
            return (
              <li key={key.id} className="flex items-start justify-between gap-3 px-3 py-2.5 text-xs">
                <div className="min-w-0 space-y-1">
                  <div className="flex flex-wrap items-center gap-1.5">
                    <span className="font-bold text-slate-900 break-all">{key.name}</span>
                    <span className={`text-[11px] font-bold px-1.5 py-0.5 rounded border ${badge.className}`}>{badge.label}</span>
                  </div>
                  <p className="text-slate-600 break-all">
                    <span className="font-mono">dmk_{key.prefix}…</span> · {[...key.projectKeys].sort().join(', ')}
                  </p>
                  <p className="text-[11px] text-slate-500">
                    <span className={state === 'usable' && key.expiringSoon ? 'font-bold text-orange-600' : undefined}>
                      만료 {formatDate(key.expiresAt)}{state === 'usable' && key.expiringSoon && ' (곧 만료)'}
                    </span>
                    {' · '}
                    {key.lastUsedAt ? `마지막 사용 ${formatDateTime(key.lastUsedAt)}` : '사용 기록 없음'}
                  </p>
                </div>
                {state === 'usable' && (
                  <Button size="sm" variant="danger" className="shrink-0" onClick={() => handleRevoke(key)}
                    disabled={revokingId !== null} aria-label={`${key.name} 키 폐기`}>
                    {revokingId === key.id ? '폐기 중...' : '폐기'}
                  </Button>
                )}
              </li>
            );
          })}
        </ul>
      )}
    </div>
  );
};

interface IssueFormProps {
  issuing: boolean;
  error: string | null;
  onSubmit: (body: McpKeyIssueRequest) => void;
  onCancel: () => void;
}

const IssueForm: React.FC<IssueFormProps> = ({ issuing, error, onSubmit, onCancel }) => {
  const [name, setName] = useState('');
  const [selected, setSelected] = useState<string[]>([]);
  const [expiryDays, setExpiryDays] = useState(DEFAULT_EXPIRY_DAYS);
  const [projects, setProjects] = useState<Project[] | null>(null);
  const [projectError, setProjectError] = useState<string | null>(null);

  const loadProjects = useCallback(async () => {
    setProjectError(null);
    try {
      setProjects((await fetchProjects()).filter((p) => p.status !== 'ARCHIVED'));
    } catch (e) {
      setProjectError(messageOf(e, '프로젝트 목록을 불러오지 못했습니다.'));
    }
  }, []);

  useEffect(() => { loadProjects(); }, [loadProjects]);

  const toggle = (projectKey: string) =>
    setSelected((prev) => (prev.includes(projectKey) ? prev.filter((k) => k !== projectKey) : [...prev, projectKey]));

  const handleSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    onSubmit({ name: name.trim(), projectKeys: selected, expiryDays });
  };

  return (
    <form onSubmit={handleSubmit} className="space-y-3">
      <label className="block text-xs font-bold text-slate-600">
        키 이름
        <input type="text" value={name} onChange={(e) => setName(e.target.value)} maxLength={MAX_NAME_LENGTH}
          placeholder="예: 아침 보고서" autoComplete="off" autoFocus required
          className="w-full mt-1 px-3 py-2 bg-slate-50 border border-slate-200 rounded-lg text-sm focus:outline-none focus:ring-2 focus:ring-indigo-500 focus:bg-white" />
      </label>

      <fieldset>
        <legend className="text-xs font-bold text-slate-600 mb-1">대상 프로젝트 (1개 이상)</legend>
        {projectError ? (
          <div role="alert" className={`${errorBoxClass} flex items-center justify-between gap-2`}>
            <span>{projectError}</span>
            <Button size="sm" onClick={loadProjects}>다시 시도</Button>
          </div>
        ) : !projects ? (
          <p role="status" className="text-xs text-slate-500">프로젝트를 불러오는 중...</p>
        ) : projects.length === 0 ? (
          <p className="text-xs text-slate-500">접근할 수 있는 프로젝트가 없습니다.</p>
        ) : (
          <div className="border border-slate-200 rounded-xl divide-y divide-slate-100 max-h-40 overflow-y-auto">
            {projects.map((p) => (
              <label key={p.projectKey} className="flex items-center gap-2 px-3 py-2 text-xs text-slate-700 cursor-pointer">
                <input type="checkbox" checked={selected.includes(p.projectKey)} onChange={() => toggle(p.projectKey)} />
                <span className="font-mono">{p.projectKey}</span>
                <span className="text-slate-500 truncate">{p.name}</span>
              </label>
            ))}
          </div>
        )}
      </fieldset>

      <label className="block text-xs font-bold text-slate-600">
        만료
        <select value={expiryDays} onChange={(e) => setExpiryDays(Number(e.target.value))}
          className="w-full mt-1 px-3 py-2 bg-slate-50 border border-slate-200 rounded-lg text-sm focus:outline-none focus:ring-2 focus:ring-indigo-500">
          {EXPIRY_OPTIONS.map((days) => <option key={days} value={days}>{days}일</option>)}
        </select>
      </label>

      {error && <p role="alert" className={errorBoxClass}>{error}</p>}
      <div className="flex justify-end gap-2">
        <Button onClick={onCancel} disabled={issuing}>취소</Button>
        <Button type="submit" variant="primary" disabled={issuing || !name.trim() || selected.length === 0}>
          {issuing ? '발급 중...' : '발급'}
        </Button>
      </div>
    </form>
  );
};

interface McpKeysPanelProps {
  issuing: boolean;
  issueError: string | null;
  onIssue: (body: McpKeyIssueRequest) => void;
  onClearError: () => void;
  onBack: () => void;
}

/** "내 정보"의 MCP 키 화면: 목록·폐기와 발급 폼. 발급 결과(원문)는 McpIssuedKeyView 가 보여 준다. */
export const McpKeysPanel: React.FC<McpKeysPanelProps> = ({ issuing, issueError, onIssue, onClearError, onBack }) => {
  const [formOpen, setFormOpen] = useState(false);

  if (formOpen) {
    return (
      <IssueForm issuing={issuing} error={issueError} onSubmit={onIssue}
        onCancel={() => { onClearError(); setFormOpen(false); }} />
    );
  }
  return (
    <div className="space-y-3">
      <p className="text-xs text-slate-600">
        AI 도구나 자동화에서 배치 상태를 조회할 때 쓰는 키입니다. 조회만 할 수 있고, 내 프로젝트 권한을 넘지 못합니다.
      </p>
      <McpKeyList
        load={fetchMyMcpKeys}
        revoke={revokeMyMcpKey}
        action={(usableCount) => (
          <Button size="sm" variant="primary" icon={<Plus size={14} />} onClick={() => setFormOpen(true)}
            disabled={usableCount >= MAX_ACTIVE_KEYS}
            title={usableCount >= MAX_ACTIVE_KEYS ? '쓰지 않는 키를 폐기한 뒤 발급하세요' : undefined}>
            새 키 발급
          </Button>
        )}
      />
      <div className="flex justify-end">
        <Button onClick={onBack}>뒤로</Button>
      </div>
    </div>
  );
};

interface McpIssuedKeyViewProps {
  issued: IssuedMcpKey;
  /** 호출자는 여기서 원문 키를 state 에서 지워야 한다. */
  onClose: () => void;
}

/** 발급 직후 한 번만 보이는 원문 키. 콘솔·저장소·URL·오류 메시지에 남기지 않는다. */
export const McpIssuedKeyView: React.FC<McpIssuedKeyViewProps> = ({ issued, onClose }) => {
  const [copyState, setCopyState] = useState<'idle' | 'copied' | 'failed'>('idle');
  const keyRef = useRef<HTMLElement>(null);

  const selectKey = () => {
    if (keyRef.current) window.getSelection()?.selectAllChildren(keyRef.current);
  };

  const handleCopy = async () => {
    try {
      await navigator.clipboard.writeText(issued.rawKey);
      setCopyState('copied');
    } catch {
      setCopyState('failed');
      selectKey();
    }
  };

  return (
    <div className="space-y-3">
      <p className="text-sm text-slate-700">
        <b className="break-all">{issued.name}</b> 키를 발급했습니다. {formatDate(issued.expiresAt)}에 만료됩니다.
      </p>
      <div className="p-3 rounded-xl border border-amber-200 bg-amber-50 text-amber-800 text-xs font-semibold flex items-start gap-2">
        <AlertTriangle size={15} className="mt-0.5 shrink-0" />
        <span>이 창을 닫으면 다시 볼 수 없습니다. 지금 안전한 곳에 저장하세요.</span>
      </div>
      <div className="flex items-stretch gap-2">
        <code ref={keyRef} tabIndex={0} aria-label="발급된 MCP 키" onClick={selectKey}
          className="flex-1 px-3 py-2 bg-slate-900 text-emerald-300 rounded-xl text-xs font-mono break-all select-all">
          {issued.rawKey}
        </code>
        <Button autoFocus onClick={handleCopy}
          icon={copyState === 'copied' ? <Check size={14} className="text-emerald-600" /> : <Copy size={14} />}>
          {copyState === 'copied' ? '복사됨' : '복사'}
        </Button>
      </div>
      {copyState === 'failed' && (
        <p role="alert" className="text-[11px] text-rose-600">자동으로 복사하지 못했습니다. 위 키를 직접 선택해 복사하세요.</p>
      )}
      <div className="flex justify-end pt-3 border-t border-slate-100">
        <Button variant="primary" onClick={onClose}>닫기</Button>
      </div>
    </div>
  );
};
