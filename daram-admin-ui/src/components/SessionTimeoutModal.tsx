import React, { useEffect, useState } from 'react';
import { Clock, RefreshCw } from 'lucide-react';
import { Button } from './Button';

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

        <h3 className="text-base font-bold text-slate-900">곧 자동 로그아웃됩니다</h3>
        <p className="text-sm text-slate-500 mt-1">
          15분 동안 조작이 없어 보안을 위해 자동으로 로그아웃됩니다.
        </p>

        <div className="my-5 p-4 bg-slate-50 rounded-xl border border-slate-200">
          <span className="text-sm text-slate-500 font-medium">자동 로그아웃까지 남은 시간</span>
          <div className="text-2xl font-mono font-black text-rose-600 mt-1">
            {timeFormatted}
          </div>
        </div>

        <div className="flex gap-2">
          <Button variant="secondary" onClick={onLogout} className="w-1/3 justify-center">
            지금 로그아웃
          </Button>
          <Button
            variant="primary"
            icon={<RefreshCw size={14} />}
            onClick={handleExtend}
            className="w-2/3 justify-center"
          >
            로그인 시간 연장 (15분)
          </Button>
        </div>
      </div>
    </div>
  );
};
