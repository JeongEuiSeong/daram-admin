import React, { useEffect, useState } from 'react';
import QRCode from 'qrcode';

interface OtpQrCodeProps {
  /** otpauth://totp/... 주소 */
  otpAuthUrl: string;
  /** 카메라를 쓸 수 없을 때 직접 입력하는 등록 키 */
  secret: string;
}

/** OTP 등록용 QR. 브라우저 안에서만 그려서 등록 키가 외부 서비스로 나가지 않는다. */
export const OtpQrCode: React.FC<OtpQrCodeProps> = ({ otpAuthUrl, secret }) => {
  const [dataUrl, setDataUrl] = useState<string>('');

  useEffect(() => {
    let cancelled = false;
    QRCode.toDataURL(otpAuthUrl, { width: 184, margin: 1 })
      .then((url) => { if (!cancelled) setDataUrl(url); })
      .catch(() => { if (!cancelled) setDataUrl(''); });
    return () => { cancelled = true; };
  }, [otpAuthUrl]);

  return (
    <div className="flex flex-col items-center gap-2">
      {dataUrl ? (
        <img src={dataUrl} alt="OTP 등록 QR 코드" width={184} height={184} className="rounded-lg border border-slate-200 bg-white" />
      ) : (
        <div className="w-[184px] h-[184px] rounded-lg border border-slate-200 bg-slate-50 flex items-center justify-center text-xs text-slate-400">
          QR 코드를 만드는 중...
        </div>
      )}
      <p className="text-xs text-slate-500">인증 앱으로 QR을 찍거나, 아래 키를 직접 입력하세요.</p>
      <code className="font-mono text-xs font-bold text-indigo-700 bg-white px-2 py-1 rounded border border-slate-200 select-all break-all text-center">
        {secret}
      </code>
    </div>
  );
};
