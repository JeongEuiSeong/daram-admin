import React, { useState } from 'react';
import { changeMyPassword } from '../api/client';
import { Button } from './Button';

interface PasswordChangeFormProps {
  onDone: () => void;
  onCancel?: () => void;
}

const inputClass =
  'w-full px-3 py-2 bg-slate-50 border border-slate-200 rounded-lg text-sm focus:outline-none focus:ring-2 focus:ring-indigo-500 focus:bg-white';

/** 현재 비밀번호 확인 후 새 비밀번호로 변경 (최근 5개 재사용 금지는 서버가 검사) */
export const PasswordChangeForm: React.FC<PasswordChangeFormProps> = ({ onDone, onCancel }) => {
  const [current, setCurrent] = useState('');
  const [next, setNext] = useState('');
  const [confirm, setConfirm] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [saving, setSaving] = useState(false);

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setError(null);
    if (next !== confirm) {
      setError('새 비밀번호와 확인 값이 다릅니다.');
      return;
    }
    setSaving(true);
    try {
      await changeMyPassword(current, next);
      onDone();
    } catch (err) {
      setError(err instanceof Error ? err.message : '비밀번호 변경 실패');
    } finally {
      setSaving(false);
    }
  };

  return (
    <form onSubmit={handleSubmit} className="space-y-3">
      <label className="block text-xs font-bold text-slate-600">
        현재 비밀번호
        <input type="password" autoComplete="current-password" value={current}
          onChange={(e) => setCurrent(e.target.value)} className={`${inputClass} mt-1`} required />
      </label>
      <label className="block text-xs font-bold text-slate-600">
        새 비밀번호
        <input type="password" autoComplete="new-password" value={next}
          onChange={(e) => setNext(e.target.value)} className={`${inputClass} mt-1`} required />
      </label>
      <label className="block text-xs font-bold text-slate-600">
        새 비밀번호 확인
        <input type="password" autoComplete="new-password" value={confirm}
          onChange={(e) => setConfirm(e.target.value)} className={`${inputClass} mt-1`} required />
      </label>
      <p className="text-[11px] text-slate-500">
        8~64자, 대문자·소문자·숫자·특수문자 중 3종류 이상. 아이디를 넣거나 같은 문자를 3번 연속 쓸 수 없고, 최근 쓴 비밀번호 5개는 다시 쓸 수 없습니다.
      </p>
      {error && <p className="text-xs text-rose-600 bg-rose-50 border border-rose-200 rounded-lg px-3 py-2">{error}</p>}
      <div className="flex justify-end gap-2">
        {onCancel && <Button onClick={onCancel} disabled={saving}>취소</Button>}
        <Button type="submit" variant="primary" disabled={saving}>{saving ? '변경 중...' : '비밀번호 변경'}</Button>
      </div>
    </form>
  );
};
