import React, { useEffect, useRef, useState } from 'react';
import { X, KeyRound, Smartphone, CheckCircle2, Bot } from 'lucide-react';
import { IssuedMcpKey, McpKeyIssueRequest, MyProfile, OtpReissueStart } from '../types';
import { confirmOtpReissue, fetchMyProfile, issueMcpKey, startOtpReissue } from '../api/client';
import { Button } from './Button';
import { PasswordChangeForm } from './PasswordChangeForm';
import { OtpQrCode } from './OtpQrCode';
import { McpIssuedKeyView, McpKeysPanel } from './McpKeysPanel';
import { ROLE_LABELS } from './Sidebar';

interface MyAccountModalProps {
  onClose: () => void;
  /** 비밀번호를 바꾸면 세션 ID 가 새로 발급되므로 세션 정보를 다시 읽는다 */
  onPasswordChanged: () => void;
}

type View = 'info' | 'password' | 'otp-verify' | 'otp-scan' | 'mcp-keys' | 'mcp-issued' | 'done';

const inputClass =
  'w-full px-3 py-2 bg-slate-50 border border-slate-200 rounded-lg text-sm focus:outline-none focus:ring-2 focus:ring-indigo-500 focus:bg-white';

const formatDate = (iso?: string) => (iso ? new Date(iso).toLocaleString('ko-KR') : '-');

/** 왼쪽 아래 사용자 영역을 누르면 뜨는 "내 정보": 계정 정보, 비밀번호 변경, OTP 재발급, MCP 키 */
export const MyAccountModal: React.FC<MyAccountModalProps> = ({ onClose, onPasswordChanged }) => {
  const [profile, setProfile] = useState<MyProfile | null>(null);
  const [view, setView] = useState<View>('info');
  const [doneMessage, setDoneMessage] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [currentPassword, setCurrentPassword] = useState('');
  const [currentOtp, setCurrentOtp] = useState('');
  const [reissue, setReissue] = useState<OtpReissueStart | null>(null);
  const [newOtp, setNewOtp] = useState('');
  const [issuedKey, setIssuedKey] = useState<IssuedMcpKey | null>(null);
  const [issuingKey, setIssuingKey] = useState(false);
  const issuingRef = useRef(false);

  const loadProfile = () => fetchMyProfile().then(setProfile).catch((e) => setError(e.message));
  useEffect(() => { loadProfile(); }, []);

  // QR 을 찍는 중과 MCP 키 원문을 보여 주는 중에는 바깥 클릭·Esc 로 닫히지 않게 한다 (화면 안의 버튼으로만 닫음).
  // 발급 응답을 기다리는 중에 닫으면 원문을 못 본 키가 남으므로 그때도 잠근다.
  const lockedOpen = view === 'otp-scan' || view === 'mcp-issued' || issuingKey;
  const closeTitle = issuingKey ? '발급 중입니다'
    : view === 'otp-scan' ? '등록을 마치거나 취소를 누르세요'
    : view === 'mcp-issued' ? '키를 저장한 뒤 아래 닫기를 누르세요'
    : '닫기';
  const requestClose = () => { if (!lockedOpen) onClose(); };

  useEffect(() => {
    const onKey = (e: KeyboardEvent) => { if (e.key === 'Escape' && !lockedOpen) onClose(); };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [onClose, lockedOpen]);

  const go = (v: View) => {
    setError(null);
    setView(v);
  };

  const finish = (message: string) => {
    setDoneMessage(message);
    setCurrentPassword('');
    setCurrentOtp('');
    setNewOtp('');
    setReissue(null);
    loadProfile();
    go('done');
  };

  const handleOtpStart = async (e: React.FormEvent) => {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      setReissue(await startOtpReissue(currentPassword, currentOtp));
      setCurrentPassword('');
      setCurrentOtp('');
      setView('otp-scan');
    } catch (err) {
      setError(err instanceof Error ? err.message : 'OTP 재발급 실패');
    } finally {
      setBusy(false);
    }
  };

  const handleOtpConfirm = async (e: React.FormEvent) => {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      await confirmOtpReissue(newOtp);
      finish('새 OTP를 등록했습니다. 이제부터 새 앱에 표시되는 번호로 로그인하세요.');
    } catch (err) {
      const message = err instanceof Error ? err.message : '새 OTP 확인 실패';
      setError(message);
      setNewOtp('');
      if (message.includes('처음부터')) {
        setReissue(null);
        setView('otp-verify');
      }
    } finally {
      setBusy(false);
    }
  };

  const handleIssueKey = async (body: McpKeyIssueRequest) => {
    if (issuingRef.current) return; // 이중 제출 방지
    issuingRef.current = true;
    setIssuingKey(true);
    setError(null);
    try {
      setIssuedKey(await issueMcpKey(body));
      setView('mcp-issued');
    } catch (err) {
      setError(err instanceof Error ? err.message : 'MCP 키를 발급하지 못했습니다.');
    } finally {
      issuingRef.current = false;
      setIssuingKey(false);
    }
  };

  const otpInput = (value: string, onChange: (v: string) => void, label: string) => (
    <label className="block text-xs font-bold text-slate-600">
      {label}
      <input type="text" inputMode="numeric" maxLength={6} value={value}
        onChange={(e) => onChange(e.target.value.replace(/\D/g, ''))}
        placeholder="000000"
        className={`${inputClass} mt-1 text-center tracking-[0.4em] font-mono font-bold`} required />
    </label>
  );

  return (
    <div className="fixed inset-0 z-50 bg-slate-900/50 flex items-center justify-center p-4" onClick={requestClose}>
      <div role="dialog" aria-modal="true" aria-labelledby="my-account-title"
        className={`w-full ${view === 'mcp-keys' || view === 'mcp-issued' ? 'max-w-lg' : 'max-w-md'} bg-white rounded-2xl shadow-xl`} onClick={(e) => e.stopPropagation()}>
        <div className="flex items-center justify-between px-5 py-4 border-b border-slate-100">
          <h2 id="my-account-title" className="font-bold text-slate-900">내 정보</h2>
          <button onClick={requestClose} disabled={lockedOpen} aria-label="닫기"
            title={closeTitle}
            className="p-1 text-slate-400 hover:text-slate-700 rounded disabled:opacity-30 disabled:cursor-not-allowed">
            <X size={18} />
          </button>
        </div>

        <div className="p-5 space-y-4">
          {view === 'info' && (
            <>
              <dl className="grid grid-cols-[auto_1fr] gap-x-4 gap-y-2 text-sm">
                <dt className="text-slate-500">아이디</dt>
                <dd className="font-mono font-bold text-slate-900">{profile?.username ?? '-'}</dd>
                <dt className="text-slate-500">역할</dt>
                <dd className="text-slate-900">{profile ? ROLE_LABELS[profile.role] ?? profile.role : '-'}</dd>
                <dt className="text-slate-500">이메일</dt>
                <dd className="text-slate-900 break-all">{profile?.email ?? '-'}</dd>
                <dt className="text-slate-500">마지막 로그인</dt>
                <dd className="text-slate-900">{formatDate(profile?.lastLoginAt)}</dd>
                <dt className="text-slate-500">비밀번호 변경일</dt>
                <dd className="text-slate-900">{formatDate(profile?.passwordChangedAt)}</dd>
              </dl>
              {error && <p className="text-xs text-rose-600">{error}</p>}
              <div className="grid grid-cols-2 gap-2 pt-2">
                <Button icon={<KeyRound size={14} />} onClick={() => go('password')} className="justify-center">비밀번호 변경</Button>
                <Button icon={<Smartphone size={14} />} onClick={() => go('otp-verify')} className="justify-center">OTP 재발급</Button>
                <Button icon={<Bot size={14} />} onClick={() => go('mcp-keys')} className="justify-center col-span-2">MCP 키</Button>
              </div>
            </>
          )}

          {view === 'password' && (
            <PasswordChangeForm
              onCancel={() => go('info')}
              onDone={() => {
                onPasswordChanged();
                finish('비밀번호를 변경했습니다.');
              }}
            />
          )}

          {view === 'otp-verify' && (
            <form onSubmit={handleOtpStart} className="space-y-3">
              <p className="text-xs text-slate-600">본인 확인을 위해 현재 비밀번호와 지금 인증 앱의 OTP 번호를 입력하세요. 새 번호를 확인하기 전까지는 기존 OTP가 그대로 유지됩니다.</p>
              <label className="block text-xs font-bold text-slate-600">
                현재 비밀번호
                <input type="password" autoComplete="current-password" value={currentPassword}
                  onChange={(e) => setCurrentPassword(e.target.value)} className={`${inputClass} mt-1`} required />
              </label>
              {otpInput(currentOtp, setCurrentOtp, '현재 OTP 번호')}
              {error && <p className="text-xs text-rose-600 bg-rose-50 border border-rose-200 rounded-lg px-3 py-2">{error}</p>}
              <div className="flex justify-end gap-2">
                <Button onClick={() => go('info')} disabled={busy}>취소</Button>
                <Button type="submit" variant="primary" disabled={busy}>{busy ? '확인 중...' : '다음'}</Button>
              </div>
            </form>
          )}

          {view === 'otp-scan' && reissue && (
            <form onSubmit={handleOtpConfirm} className="space-y-3">
              <OtpQrCode otpAuthUrl={reissue.otpAuthUrl} secret={reissue.otpSecret} />
              {otpInput(newOtp, setNewOtp, '새로 등록한 앱의 6자리 번호')}
              <p className="text-[11px] text-slate-500">10분 안에 확인해야 합니다. 확인 전에 창을 닫으면 기존 OTP가 그대로 유지됩니다.</p>
              {error && <p className="text-xs text-rose-600 bg-rose-50 border border-rose-200 rounded-lg px-3 py-2">{error}</p>}
              <div className="flex justify-end gap-2">
                <Button onClick={() => { setReissue(null); go('info'); }} disabled={busy}>취소</Button>
                <Button type="submit" variant="primary" disabled={busy}>{busy ? '확인 중...' : '등록 완료'}</Button>
              </div>
            </form>
          )}

          {view === 'mcp-keys' && (
            <McpKeysPanel issuing={issuingKey} issueError={error} onIssue={handleIssueKey}
              onClearError={() => setError(null)} onBack={() => go('info')} />
          )}

          {view === 'mcp-issued' && issuedKey && (
            <McpIssuedKeyView issued={issuedKey} onClose={() => { setIssuedKey(null); go('mcp-keys'); }} />
          )}

          {view === 'done' && (
            <div className="text-center space-y-3 py-2">
              <CheckCircle2 size={32} className="mx-auto text-emerald-500" />
              <p className="text-sm text-slate-700">{doneMessage}</p>
              <Button variant="primary" onClick={() => go('info')}>확인</Button>
            </div>
          )}
        </div>
      </div>
    </div>
  );
};
