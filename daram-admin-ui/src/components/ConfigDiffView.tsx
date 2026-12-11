import React, { useMemo, useState } from 'react';
import { ChevronDown, ChevronRight, Minus, Pencil, Plus } from 'lucide-react';
import { ConfigChange, SECTION_LABELS, diffConfig, entityLabel, formatValue } from '../utils/configDiff';

interface ConfigDiffViewProps {
  /** 최신 배포 버전 contentJson (배포 이력이 없으면 null) */
  publishedJson: string | null;
  publishedVersion?: number;
  draftJson: string;
}

const KIND_STYLE: Record<ConfigChange['kind'], { label: string; className: string; icon: React.ReactNode }> = {
  ADDED: { label: '추가', className: 'bg-emerald-50 text-emerald-700 border-emerald-200', icon: <Plus size={12} /> },
  REMOVED: { label: '삭제', className: 'bg-rose-50 text-rose-700 border-rose-200', icon: <Minus size={12} /> },
  CHANGED: { label: '변경', className: 'bg-amber-50 text-amber-800 border-amber-200', icon: <Pencil size={12} /> },
};

/** 한쪽에만 있는 항목(시스템/API/플래그 등)는 이름을 함께 보여 준다 */
const describeEntity = (change: ConfigChange) => {
  const name = entityLabel(change.kind === 'REMOVED' ? change.before : change.after);
  return name ? ` (${name})` : '';
};

const ChangeRow: React.FC<{ change: ConfigChange }> = ({ change }) => {
  const style = KIND_STYLE[change.kind];
  const entity = describeEntity(change);
  const isEntity = entity !== '';
  return (
    <li className="flex items-start gap-2 py-1.5 text-[13px]">
      <span className={`shrink-0 inline-flex items-center gap-1 px-1.5 py-0.5 rounded border font-semibold ${style.className}`}>
        {style.icon}
        {style.label}
      </span>
      <div className="min-w-0">
        <span className="font-mono text-slate-700 break-all">{change.path.join(' › ') || '(전체)'}</span>
        {isEntity ? (
          <span className="text-slate-500">{entity}</span>
        ) : change.kind === 'CHANGED' ? (
          <span className="font-mono break-all">
            {' : '}
            <span className="text-rose-600 line-through">{formatValue(change.before)}</span>
            {' → '}
            <span className="text-emerald-700 font-semibold">{formatValue(change.after)}</span>
          </span>
        ) : (
          <span className="font-mono text-slate-600 break-all">
            {' : '}
            {formatValue(change.kind === 'ADDED' ? change.after : change.before)}
          </span>
        )}
      </div>
    </li>
  );
};

export const ConfigDiffView: React.FC<ConfigDiffViewProps> = ({ publishedJson, publishedVersion, draftJson }) => {
  const [showRaw, setShowRaw] = useState(false);

  const { changes, error } = useMemo(() => {
    try {
      return { changes: diffConfig(publishedJson, draftJson), error: null as string | null };
    } catch (e: any) {
      return { changes: [] as ConfigChange[], error: e?.message ?? 'JSON 파싱 실패' };
    }
  }, [publishedJson, draftJson]);

  const bySection = useMemo(() => {
    const groups = new Map<string, ConfigChange[]>();
    for (const c of changes) {
      groups.set(c.section, [...(groups.get(c.section) ?? []), c]);
    }
    return groups;
  }, [changes]);

  const rawPretty = useMemo(() => {
    try {
      return JSON.stringify(JSON.parse(draftJson), null, 2);
    } catch {
      return draftJson;
    }
  }, [draftJson]);

  const baseline = publishedJson
    ? `배포된 v${publishedVersion ?? '?'} 대비`
    : '배포 이력 없음 — 전체가 새 항목';

  return (
    <div className="space-y-3">
      <div className="flex items-center justify-between">
        <h4 className="text-sm font-bold text-slate-700">
          변경 사항 <span className="font-normal text-slate-500">({baseline})</span>
        </h4>
        {changes.length > 0 && (
          <span className="text-xs text-slate-500">
            {(['ADDED', 'CHANGED', 'REMOVED'] as const)
              .map((k) => [KIND_STYLE[k].label, changes.filter((c) => c.kind === k).length] as const)
              .filter(([, n]) => n > 0)
              .map(([label, n]) => `${label} ${n}`)
              .join(' · ')}
          </span>
        )}
      </div>

      {error ? (
        <div className="p-3 rounded-lg border border-rose-200 bg-rose-50 text-[13px] text-rose-700">
          변경 사항을 계산하지 못했습니다: {error}
        </div>
      ) : changes.length === 0 ? (
        <div className="p-4 rounded-lg border border-slate-200 bg-slate-50 text-[13px] text-slate-500 text-center">
          현재 배포된 버전과 동일합니다. 배포할 변경 사항이 없습니다.
        </div>
      ) : (
        <div className="space-y-3">
          {[...bySection.entries()].map(([section, items]) => (
            <div key={section} className="rounded-lg border border-slate-200">
              <div className="px-3 py-2 border-b border-slate-100 bg-slate-50 text-[13px] font-semibold text-slate-700 rounded-t-lg">
                {SECTION_LABELS[section] ?? section} <span className="text-slate-500 font-normal">({items.length})</span>
              </div>
              <ul className="px-3 py-1 divide-y divide-slate-50">
                {items.map((c, i) => (
                  <ChangeRow key={`${c.kind}-${c.path.join('/')}-${i}`} change={c} />
                ))}
              </ul>
            </div>
          ))}
        </div>
      )}

      <div>
        <button
          type="button"
          onClick={() => setShowRaw((v) => !v)}
          className="inline-flex items-center gap-1 text-[13px] text-slate-500 hover:text-slate-700"
        >
          {showRaw ? <ChevronDown size={12} /> : <ChevronRight size={12} />}
          변경 내용 원문(JSON) 보기
        </button>
        {showRaw && (
          <pre className="mt-2 bg-slate-900 text-slate-200 p-4 rounded-lg text-xs font-mono max-h-[420px] overflow-auto">
            {rawPretty}
          </pre>
        )}
      </div>
    </div>
  );
};

/** 배포 대상 변경이 있는지 (배포 버튼 활성화 판단용) */
export const hasConfigChanges = (publishedJson: string | null, draftJson: string): boolean => {
  try {
    return diffConfig(publishedJson, draftJson).length > 0;
  } catch {
    return true; // 계산 실패 시 배포를 막지 않는다 (서버 검증이 최종 판단)
  }
};
