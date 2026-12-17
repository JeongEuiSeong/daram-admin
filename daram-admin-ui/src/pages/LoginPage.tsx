import React, { useState } from 'react';
import { Button } from '../components/Button';
import { loginStep1, loginStep2 } from '../api/client';
import { AuthSessionUser } from '../types';
import { OtpQrCode } from '../components/OtpQrCode';
import { ShieldCheck, Lock, User, KeyRound, AlertTriangle, ArrowRight, CheckCircle2, QrCode } from 'lucide-react';

interface LoginPageProps {
  onLoginSuccess: (user: AuthSessionUser) => void;
  /** 로그인 화면으로 돌아온 이유 (계정 잠김, 세션 끊김 등) */
  notice?: string | null;
}

export const LoginPage: React.FC<LoginPageProps> = ({ onLoginSuccess, notice }) => {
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
          <h1 className="text-2xl font-black tracking-tight">다람 관리 콘솔</h1>

          <div className="mt-4 flex justify-center items-center gap-2 text-xs font-semibold">
            <span className={`px-2 py-0.5 rounded-full ${step === 'CREDENTIALS' ? 'bg-white text-indigo-700 font-bold' : 'bg-indigo-700/60 text-white'}`}>
              1. 아이디·비밀번호
            </span>
            <span className="text-white/40">→</span>
            <span className={`px-2 py-0.5 rounded-full ${step === 'OTP' ? 'bg-white text-indigo-700 font-bold' : 'bg-indigo-700/60 text-white'}`}>
              2. OTP 인증
            </span>
          </div>
        </div>

        {/* Content Body */}
        <div className="p-6 sm:p-8">
          {notice && !errorMsg && (
            <div className="mb-5 p-3.5 bg-amber-50 border border-amber-200 rounded-xl flex items-start gap-2.5 text-sm text-amber-800">
              <AlertTriangle size={16} className="text-amber-500 shrink-0 mt-0.5" />
              <div>{notice}</div>
            </div>
          )}
          {errorMsg && (
            <div className="mb-5 p-3.5 bg-rose-50 border border-rose-200 rounded-xl flex items-start gap-2.5 text-sm text-rose-700 animate-shake">
              <AlertTriangle size={16} className="text-rose-500 shrink-0 mt-0.5" />
              <div>
                <span className="font-bold">로그인 실패:</span> {errorMsg}
              </div>
            </div>
          )}

          {step === 'CREDENTIALS' ? (
            <form onSubmit={handleStep1Submit} className="space-y-4">
              <div>
                <label className="block text-sm font-bold text-slate-700 mb-1.5">
                  아이디
                </label>
                <div className="relative">
                  <User size={16} className="absolute left-3.5 top-3 text-slate-400" />
                  <input
                    type="text"
                    value={username}
                    onChange={(e) => setUsername(e.target.value)}
                    placeholder="아이디 입력"
                    className="w-full pl-10 pr-4 py-2.5 bg-slate-50 border border-slate-200 rounded-xl text-sm text-slate-900 focus:outline-none focus:ring-2 focus:ring-indigo-500 focus:bg-white transition-all font-medium"
                    required
                    autoFocus
                  />
                </div>
              </div>

              <div>
                <label className="block text-sm font-bold text-slate-700 mb-1.5">
                  비밀번호
                </label>
                <div className="relative">
                  <Lock size={16} className="absolute left-3.5 top-3 text-slate-400" />
                  <input
                    type="password"
                    value={password}
                    onChange={(e) => setPassword(e.target.value)}
                    placeholder="비밀번호 입력"
                    className="w-full pl-10 pr-4 py-2.5 bg-slate-50 border border-slate-200 rounded-xl text-sm text-slate-900 focus:outline-none focus:ring-2 focus:ring-indigo-500 focus:bg-white transition-all font-medium"
                    required
                  />
                </div>
              </div>

              <div className="pt-2">
                <Button
                  type="submit"
                  variant="primary"
                  disabled={loading}
                  className="w-full justify-center"
                >
                  {loading ? '확인 중...' : '다음: OTP 인증'}
                  <ArrowRight size={15} />
                </Button>
              </div>

              <div className="mt-4 p-3 bg-slate-50 rounded-xl border border-slate-100 text-xs text-slate-500 space-y-1">
                <p className="font-bold text-slate-700 flex items-center gap-1">
                  <ShieldCheck size={13} className="text-indigo-600" />
                  로그인 안내
                </p>
                <p>• 비밀번호나 OTP를 연속 5회 틀리면 계정이 잠깁니다.</p>
                <p>• 90일 이상 로그인하지 않으면 계정이 휴면 상태가 됩니다.</p>
                <p>• 15분 동안 조작이 없으면 자동으로 로그아웃됩니다.</p>
              </div>
            </form>
          ) : (
            <form onSubmit={handleStep2Submit} className="space-y-4">
              <div className="text-center pb-2">
                <div className="w-12 h-12 bg-indigo-50 text-indigo-600 rounded-full flex items-center justify-center mx-auto mb-2">
                  <KeyRound size={24} />
                </div>
                <h3 className="font-bold text-slate-900 text-sm">OTP 인증</h3>
                <p className="text-xs text-slate-500 mt-1">
                  {otpInfo?.message || '스마트폰 인증 앱에 표시된 6자리 번호를 입력하세요.'}
                </p>
              </div>

              {otpInfo?.otpSecret && (
                <div className="p-3 bg-amber-50 border border-amber-200 rounded-xl text-xs text-amber-800 space-y-2">
                  <div className="font-bold flex items-center gap-1">
                    <QrCode size={13} />
                    OTP 등록 (최초 로그인)
                  </div>
                  {otpInfo.qrCodeUrl ? (
                    <OtpQrCode otpAuthUrl={otpInfo.qrCodeUrl} secret={otpInfo.otpSecret} />
                  ) : (
                    <div className="font-mono font-black text-xs text-indigo-700 select-all bg-white p-1 rounded border border-amber-200 text-center">
                      {otpInfo.otpSecret}
                    </div>
                  )}
                </div>
              )}

              <div>
                <label className="block text-sm font-bold text-slate-700 mb-1.5 text-center">
                  6자리 인증 번호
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
                <Button
                  variant="secondary"
                  onClick={() => {
                    setStep('CREDENTIALS');
                    setOtpCode('');
                    setErrorMsg(null);
                  }}
                  className="w-1/3 justify-center"
                >
                  이전
                </Button>
                <Button
                  type="submit"
                  variant="primary"
                  disabled={loading || otpCode.length !== 6}
                  className="w-2/3 justify-center"
                >
                  {loading ? '확인 중...' : '로그인 완료'}
                  <CheckCircle2 size={15} />
                </Button>
              </div>
            </form>
          )}
        </div>
      </div>
    </div>
  );
};
