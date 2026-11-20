import React, { useEffect, useState } from 'react';
import { AlertCircle, Clock, RefreshCw } from 'lucide-react';

interface SessionTimeoutModalProps {
  onExtendSession: () => void;
  onLogout: () => void;
}

const TIMEOUT_SECONDS = 15 * 60; // 15분
const WARNING_SECONDS = 2 * 60;  // 2분 전 경고

export const SessionTimeoutModal: React.FC<SessionTimeoutModalProps> = ({ onExtendSession, onLogout }) => {
  const [remainingSeconds, setRemainingSeconds] = useState(TIMEOUT_SECONDS);
  const [showWarning, setShowWarning] = useState(false);

  useEffect(() => {
    let timer = setInterval(() => {
      setRemainingSeconds((prev) => {
        if (prev <= 1) {
          clearInterval(timer);
          onLogout();
          return 0;
        }
        return prev - 1;
      });
    }, 1000);

    const resetTimer = () => {
      // 마우스나 키보드 이벤트 발생 시 유휴 타이머 연장 (경고창이 뜨지 않은 평상시)
      setRemainingSeconds((prev) => {
        if (prev > WARNING_SECONDS) {
          return TIMEOUT_SECONDS;
        }
        return prev;
      });
    };

    window.addEventListener('mousemove', resetTimer);
    window.addEventListener('keydown', resetTimer);
    window.addEventListener('click', resetTimer);

    return () => {
      clearInterval(timer);
      window.removeEventListener('mousemove', resetTimer);
      window.removeEventListener('keydown', resetTimer);
      window.removeEventListener('click', resetTimer);
    };
  }, [onLogout]);

  useEffect(() => {
    if (remainingSeconds <= WARNING_SECONDS && remainingSeconds > 0) {
      setShowWarning(true);
    } else {
      setShowWarning(false);
    }
  }, [remainingSeconds]);

  if (!showWarning) return null;

  const minutes = Math.floor(remainingSeconds / 60);
  const seconds = remainingSeconds % 60;
  const timeFormatted = `${String(minutes).padStart(2, '0')}:${String(seconds).padStart(2, '0')}`;

  const handleExtend = () => {
    setRemainingSeconds(TIMEOUT_SECONDS);
    setShowWarning(false);
    onExtendSession();
  };

  return (
    <div className="fixed inset-0 bg-slate-900/60 backdrop-blur-sm z-50 flex items-center justify-center p-4">
      <div className="bg-white rounded-2xl max-w-sm w-full p-6 shadow-2xl border border-slate-200 text-center animate-bounce-subtle">
        <div className="w-14 h-14 bg-amber-50 text-amber-600 rounded-full flex items-center justify-center mx-auto mb-3">
          <Clock size={30} />
        </div>

        <h3 className="text-base font-bold text-slate-900">로그인 세션 만료 예정 안내</h3>
        <p className="text-xs text-slate-500 mt-1">
          금융권 보안 규정에 따라 15분 동안 조작이 없어 보안을 위해 자동 로그아웃됩니다.
        </p>

        <div className="my-5 p-4 bg-slate-50 rounded-xl border border-slate-200">
          <span className="text-xs text-slate-400 font-medium">자동 로그아웃까지 남은 시간</span>
          <div className="text-2xl font-mono font-black text-rose-600 mt-1">
            {timeFormatted}
          </div>
        </div>

        <div className="flex gap-2">
          <button
            onClick={onLogout}
            className="w-1/3 py-2.5 bg-slate-100 hover:bg-slate-200 text-slate-700 rounded-xl text-xs font-bold"
          >
            지금 로그아웃
          </button>
          <button
            onClick={handleExtend}
            className="w-2/3 py-2.5 bg-indigo-600 hover:bg-indigo-700 text-white rounded-xl text-xs font-bold flex items-center justify-center gap-1.5 shadow-md shadow-indigo-600/30"
          >
            <RefreshCw size={14} />
            세션 연장하기 (15분)
          </button>
        </div>
      </div>
    </div>
  );
};
