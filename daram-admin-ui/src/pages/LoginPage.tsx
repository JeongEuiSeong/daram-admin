import React, { useState } from 'react';
import { loginStep1, loginStep2 } from '../api/client';
import { AuthSessionUser } from '../types';
import { ShieldCheck, Lock, User, KeyRound, AlertTriangle, ArrowRight, CheckCircle2, QrCode } from 'lucide-react';

interface LoginPageProps {
  onLoginSuccess: (user: AuthSessionUser) => void;
}

export const LoginPage: React.FC<LoginPageProps> = ({ onLoginSuccess }) => {
  const [step, setStep] = useState<'CREDENTIALS' | 'OTP'>('CREDENTIALS');
  const [username, setUsername] = useState('');
  const [password, setPassword] = useState('');
  const [otpCode, setOtpCode] = useState('');
  const [errorMsg, setErrorMsg] = useState<string | null>(null);
  const [loading, setLoading] = useState(false);
  const [otpInfo, setOtpInfo] = useState<{ otpSecret?: string; qrCodeUrl?: string; message?: string } | null>(null);

  // 1단계: ID / PW 검증
  const handleStep1Submit = async (e: React.FormEvent) => {
    e.preventDefault();
    setErrorMsg(null);
    setLoading(true);

    try {
      const res = await loginStep1(username, password);
      setOtpInfo(res);
      setStep('OTP');
    } catch (err: any) {
      setErrorMsg(err.message || '로그인에 실패했습니다.');
    } finally {
      setLoading(false);
    }
  };

  // 2단계: Google OTP 6자리 검증
  const handleStep2Submit = async (e: React.FormEvent) => {
    e.preventDefault();
    setErrorMsg(null);
    setLoading(true);

    try {
      const user = await loginStep2(username, otpCode);
      onLoginSuccess(user);
    } catch (err: any) {
      setErrorMsg(err.message || 'OTP 검증에 실패했습니다.');
    } finally {
      setLoading(false);
    }
  };

  return (
    <div className="min-h-screen bg-gradient-to-br from-slate-900 via-indigo-950 to-slate-900 flex items-center justify-center p-4">
      <div className="w-full max-w-md bg-white rounded-2xl shadow-2xl border border-slate-200 overflow-hidden">
        {/* Header Banner */}
        <div className="bg-indigo-600 px-6 py-8 text-center text-white relative">
          <div className="w-14 h-14 bg-white/10 rounded-2xl flex items-center justify-center mx-auto mb-3 backdrop-blur-sm border border-white/20">
            <ShieldCheck size={32} className="text-white" />
          </div>
          <h1 className="text-2xl font-black tracking-tight">Daram Admin Console</h1>
          <p className="text-xs text-indigo-100 mt-1 font-medium">
            금융권 수준 다중 인증 (2FA) & 실시간 감사 추적 시스템
          </p>

          <div className="mt-4 flex justify-center items-center gap-2 text-[11px] font-mono font-semibold">
            <span className={`px-2 py-0.5 rounded-full ${step === 'CREDENTIALS' ? 'bg-white text-indigo-700 font-bold' : 'bg-indigo-700/60 text-white'}`}>
              1. ID / Password
            </span>
            <span className="text-white/40">→</span>
            <span className={`px-2 py-0.5 rounded-full ${step === 'OTP' ? 'bg-white text-indigo-700 font-bold' : 'bg-indigo-700/60 text-white'}`}>
              2. Google OTP
            </span>
          </div>
        </div>

        {/* Content Body */}
        <div className="p-6 sm:p-8">
          {errorMsg && (
            <div className="mb-5 p-3.5 bg-rose-50 border border-rose-200 rounded-xl flex items-start gap-2.5 text-xs text-rose-700 animate-shake">
              <AlertTriangle size={16} className="text-rose-500 shrink-0 mt-0.5" />
              <div>
                <span className="font-bold">인증 실패:</span> {errorMsg}
              </div>
            </div>
          )}

          {step === 'CREDENTIALS' ? (
            <form onSubmit={handleStep1Submit} className="space-y-4">
              <div>
                <label className="block text-xs font-bold text-slate-700 mb-1.5">
                  관리자 계정 ID
                </label>
                <div className="relative">
                  <User size={16} className="absolute left-3.5 top-3 text-slate-400" />
                  <input
                    type="text"
                    value={username}
                    onChange={(e) => setUsername(e.target.value)}
                    placeholder="아이디 입력 (예: admin)"
                    className="w-full pl-10 pr-4 py-2.5 bg-slate-50 border border-slate-200 rounded-xl text-xs text-slate-900 focus:outline-none focus:ring-2 focus:ring-indigo-500 focus:bg-white transition-all font-medium"
                    required
                    autoFocus
                  />
                </div>
              </div>

              <div>
                <label className="block text-xs font-bold text-slate-700 mb-1.5">
                  비밀번호
                </label>
                <div className="relative">
                  <Lock size={16} className="absolute left-3.5 top-3 text-slate-400" />
                  <input
                    type="password"
                    value={password}
                    onChange={(e) => setPassword(e.target.value)}
                    placeholder="비밀번호 입력"
                    className="w-full pl-10 pr-4 py-2.5 bg-slate-50 border border-slate-200 rounded-xl text-xs text-slate-900 focus:outline-none focus:ring-2 focus:ring-indigo-500 focus:bg-white transition-all font-medium"
                    required
                  />
                </div>
              </div>

              <div className="pt-2">
                <button
                  type="submit"
                  disabled={loading}
                  className="w-full py-3 bg-indigo-600 hover:bg-indigo-700 text-white rounded-xl text-xs font-bold flex items-center justify-center gap-2 shadow-lg shadow-indigo-600/30 transition-all disabled:opacity-50"
                >
                  {loading ? '인증 확인 중...' : '다음: Google OTP 인증'}
                  <ArrowRight size={15} />
                </button>
              </div>

              <div className="mt-4 p-3 bg-slate-50 rounded-xl border border-slate-100 text-[11px] text-slate-500 space-y-1">
                <p className="font-bold text-slate-700 flex items-center gap-1">
                  <ShieldCheck size={13} className="text-indigo-600" />
                  금융권 보안 규칙 적용 중
                </p>
                <p>• 비밀번호/OTP 연속 5회 오류 시 계정이 즉시 잠깁니다.</p>
                <p>• 90일 이상 미로그인 시 계정이 휴면 비활성화됩니다.</p>
                <p>• 15분 동안 조작이 없을 경우 보안을 위해 자동 로그아웃됩니다.</p>
              </div>
            </form>
          ) : (
            <form onSubmit={handleStep2Submit} className="space-y-4">
              <div className="text-center pb-2">
                <div className="w-12 h-12 bg-indigo-50 text-indigo-600 rounded-full flex items-center justify-center mx-auto mb-2">
                  <KeyRound size={24} />
                </div>
                <h3 className="font-bold text-slate-900 text-sm">Google OTP 인증</h3>
                <p className="text-xs text-slate-500 mt-1">
                  {otpInfo?.message || '스마트폰 Google Authenticator의 6자리 번호를 입력하세요.'}
                </p>
              </div>

              {otpInfo?.otpSecret && (
                <div className="p-3 bg-amber-50 border border-amber-200 rounded-xl text-[11px] text-amber-800 space-y-1">
                  <div className="font-bold flex items-center gap-1">
                    <QrCode size={13} />
                    최초 로그인 OTP 등록 키:
                  </div>
                  <div className="font-mono font-black text-xs text-indigo-700 select-all bg-white p-1 rounded border border-amber-200 text-center">
                    {otpInfo.otpSecret}
                  </div>
                  <p className="text-[10px] text-amber-700">
                    Google Authenticator 앱에서 "설정 키 입력"을 누르고 위 키를 등록하세요.
                  </p>
                </div>
              )}

              <div>
                <label className="block text-xs font-bold text-slate-700 mb-1.5 text-center">
                  6자리 일회용 번호 (OTP)
                </label>
                <input
                  type="text"
                  maxLength={6}
                  value={otpCode}
                  onChange={(e) => setOtpCode(e.target.value.replace(/\D/g, ''))}
                  placeholder="000000"
                  className="w-full text-center tracking-[0.5em] text-xl font-mono font-black py-3 bg-slate-50 border border-slate-200 rounded-xl text-slate-900 focus:outline-none focus:ring-2 focus:ring-indigo-500 focus:bg-white transition-all"
                  required
                  autoFocus
                />
              </div>

              <div className="flex gap-2 pt-2">
                <button
                  type="button"
                  onClick={() => {
                    setStep('CREDENTIALS');
                    setOtpCode('');
                    setErrorMsg(null);
                  }}
                  className="w-1/3 py-2.5 bg-slate-100 hover:bg-slate-200 text-slate-700 rounded-xl text-xs font-bold"
                >
                  이전
                </button>
                <button
                  type="submit"
                  disabled={loading || otpCode.length !== 6}
                  className="w-2/3 py-2.5 bg-indigo-600 hover:bg-indigo-700 text-white rounded-xl text-xs font-bold flex items-center justify-center gap-2 shadow-lg shadow-indigo-600/30 disabled:opacity-50"
                >
                  {loading ? '검증 중...' : '로그인 완료'}
                  <CheckCircle2 size={15} />
                </button>
              </div>
            </form>
          )}
        </div>
      </div>
    </div>
  );
};
