import React, { useEffect, useRef, useState } from 'react';
import { AlertTriangle, Check, Copy, KeyRound } from 'lucide-react';

interface Props {
  clientName: string;
  /** 원문 키. 이 모달이 닫히면 호출자는 반드시 이 값을 state에서 지워야 한다. */
  rawKey: string;
  onClose: () => void;
}

/**
 * SDK 클라이언트 키 1회 표시 모달.
 * 원문 키는 콘솔/스토리지/URL에 남기지 않으며, "저장했습니다" 확인 전에는 배경 클릭/Esc로 닫을 수 없다.
 */
export const IssuedKeyModal: React.FC<Props> = ({ clientName, rawKey, onClose }) => {
  const [saved, setSaved] = useState(false);
  const [copied, setCopied] = useState(false);
  const [copyFailed, setCopyFailed] = useState(false);
  const keyRef = useRef<HTMLElement>(null);
  const timer = useRef<number | undefined>(undefined);

  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape' && saved) onClose();
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [saved, onClose]);

  useEffect(() => () => window.clearTimeout(timer.current), []);

  const selectKey = () => {
    const el = keyRef.current;
    if (!el) return;
    const range = document.createRange();
    range.selectNodeContents(el);
    const sel = window.getSelection();
    sel?.removeAllRanges();
    sel?.addRange(range);
  };

  const handleCopy = async () => {
    try {
      if (!navigator.clipboard) throw new Error('clipboard unavailable');
      await navigator.clipboard.writeText(rawKey);
      setCopied(true);
      setCopyFailed(false);
      window.clearTimeout(timer.current);
      timer.current = window.setTimeout(() => setCopied(false), 2000);
    } catch {
      setCopyFailed(true);
      selectKey();
    }
  };

  return (
    <div className="fixed inset-0 bg-slate-900/60 backdrop-blur-sm z-[60] flex items-center justify-center p-4" role="dialog" aria-modal="true">
      <div className="bg-white rounded-2xl max-w-lg w-full p-6 shadow-2xl border border-slate-200 space-y-4">
        <h3 className="text-base font-bold text-slate-900 flex items-center gap-2">
          <KeyRound size={18} className="text-indigo-600" />
          SDK 클라이언트 키 발급 - <span className="font-mono">{clientName}</span>
        </h3>

        <div className="p-3 rounded-xl border border-amber-200 bg-amber-50 text-amber-800 text-xs font-semibold flex items-start gap-2">
          <AlertTriangle size={15} className="mt-0.5 shrink-0" />
          <span>이 창을 닫으면 키를 다시 볼 수 없습니다. 서비스의 DARAM_SDK_CLIENT_KEY에 지금 저장하세요.</span>
        </div>

        <div className="flex items-stretch gap-2">
          <code
            ref={keyRef}
            onClick={selectKey}
            className="flex-1 px-3 py-2 bg-slate-900 text-emerald-300 rounded-xl text-xs font-mono break-all select-all"
          >
            {rawKey}
          </code>
          <button
            type="button"
            onClick={handleCopy}
            className="px-3 bg-slate-100 hover:bg-slate-200 text-slate-700 rounded-xl text-xs font-bold flex items-center gap-1.5"
          >
            {copied ? <Check size={14} className="text-emerald-600" /> : <Copy size={14} />}
            {copied ? '복사됨' : '복사'}
          </button>
        </div>
        {copyFailed && <p className="text-[11px] text-rose-600">자동 복사를 사용할 수 없습니다. 키를 직접 선택해 복사하세요.</p>}

        <label className="flex items-center gap-2 text-xs font-bold text-slate-700 cursor-pointer">
          <input type="checkbox" checked={saved} onChange={(e) => setSaved(e.target.checked)} className="rounded border-slate-300" />
          저장했습니다
        </label>

        <div className="flex justify-end pt-3 border-t border-slate-100">
          <button
            type="button"
            onClick={onClose}
            disabled={!saved}
            className="px-5 py-2 bg-indigo-600 hover:bg-indigo-700 disabled:bg-slate-300 disabled:cursor-not-allowed text-white rounded-xl text-xs font-bold"
          >
            닫기
          </button>
        </div>
      </div>
    </div>
  );
};
