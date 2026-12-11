import React, { useState } from 'react';
import { executeAgentTest } from '../api/client';
import { Button } from '../components/Button';
import { navLabel } from '../navigation';
import { Terminal, Play, CheckCircle2, AlertCircle, Wifi } from 'lucide-react';

export const TestConsolePage: React.FC = () => {
  const [url, setUrl] = useState('https://httpbin.org/get');
  const [method, setMethod] = useState('GET');
  const [body, setBody] = useState('');
  const [loading, setLoading] = useState(false);
  const [result, setResult] = useState<any>(null);

  const handleRun = async (e: React.FormEvent) => {
    e.preventDefault();
    setLoading(true);
    setResult(null);
    try {
      const res = await executeAgentTest(url, method, { 'X-Test-By': 'Daram-Console' }, body);
      setResult(res);
    } catch (e: any) {
      setResult({ success: false, errorMessage: e.message });
    } finally {
      setLoading(false);
    }
  };

  return (
    <div className="space-y-6">
      <div>
        <h2 className="text-xl font-bold text-slate-900">{navLabel('test-console')}</h2>
        <p className="text-sm text-slate-500">
          외부 서비스가 연결되는지, 호출하면 어떤 응답이 오는지 미리 확인합니다. 테스트는 실제 서비스 네트워크에 놓인 테스트 전용 서버에서 실행됩니다.
        </p>
      </div>

      <div className="bg-white rounded-xl border border-slate-200 p-6 shadow-sm space-y-4">
        <form onSubmit={handleRun} className="space-y-4">
          <div className="flex gap-3">
            <select
              value={method}
              onChange={(e) => setMethod(e.target.value)}
              className="border border-slate-300 rounded-lg px-3 py-2 text-xs font-bold font-mono bg-slate-50 text-slate-800"
            >
              <option value="GET">GET</option>
              <option value="POST">POST</option>
              <option value="PUT">PUT</option>
              <option value="DELETE">DELETE</option>
            </select>
            <input
              type="text"
              value={url}
              onChange={(e) => setUrl(e.target.value)}
              placeholder="https://api.partner.com/v1/..."
              className="flex-1 border border-slate-300 rounded-lg px-3 py-2 text-xs font-mono focus:outline-none focus:ring-2 focus:ring-indigo-500"
              required
            />
            <Button type="submit" variant="primary" disabled={loading} icon={<Play size={14} />}>
              {loading ? '테스트 실행 중...' : '테스트 실행'}
            </Button>
          </div>

          {(method === 'POST' || method === 'PUT') && (
            <div>
              <label className="block text-xs font-bold text-slate-700 mb-1">요청 내용 (JSON):</label>
              <textarea
                value={body}
                onChange={(e) => setBody(e.target.value)}
                rows={4}
                className="w-full border border-slate-300 rounded-lg p-2.5 font-mono text-xs focus:outline-none focus:ring-2 focus:ring-indigo-500"
                placeholder='{"sample": "data"}'
              />
            </div>
          )}
        </form>
      </div>

      {result && (
        <div className="bg-white rounded-xl border border-slate-200 p-6 shadow-sm space-y-5">
          <div className="flex justify-between items-center pb-3 border-b border-slate-100">
            <div className="flex items-center gap-3">
              <span
                className={`text-xs px-2.5 py-1 rounded-full font-bold flex items-center gap-1.5 ${
                  result.success ? 'bg-emerald-50 text-emerald-700' : 'bg-rose-50 text-rose-700'
                }`}
              >
                {result.success ? <CheckCircle2 size={15} /> : <AlertCircle size={15} />}
                {result.success ? `성공 (${result.statusCode})` : '실패'}
              </span>
              {result.durationMs !== undefined && (
                <span className="text-xs font-mono text-slate-500">소요시간: {result.durationMs} ms</span>
              )}
            </div>
          </div>

          {/* Diagnostic Info */}
          {result.diagnostic && (
            <div className="bg-slate-50 p-4 rounded-lg border border-slate-100 space-y-2 text-xs">
              <h4 className="font-bold text-slate-800 flex items-center gap-1.5">
                <Wifi size={14} className="text-indigo-600" />
                연결 진단 결과:
              </h4>
              <div className="grid grid-cols-3 gap-2 font-mono">
                <div>
                  <span className="text-slate-500">주소 확인:</span>{' '}
                  <span className={result.diagnostic.dnsResolved ? 'text-emerald-600 font-bold' : 'text-rose-600'}>
                    {result.diagnostic.dnsResolved ? `정상 (${result.diagnostic.dnsDurationMs}ms)` : '실패'}
                  </span>
                </div>
                <div>
                  <span className="text-slate-500">서버 연결:</span>{' '}
                  <span className={result.diagnostic.tcpConnected ? 'text-emerald-600 font-bold' : 'text-rose-600'}>
                    {result.diagnostic.tcpConnected ? `정상 (${result.diagnostic.tcpDurationMs}ms)` : '실패'}
                  </span>
                </div>
                <div>
                  <span className="text-slate-500">보안 연결:</span>{' '}
                  <span className={result.diagnostic.tlsSuccess ? 'text-emerald-600 font-bold' : 'text-slate-500'}>
                    {result.diagnostic.tlsSuccess ? `정상 (${result.diagnostic.tlsDurationMs}ms)` : '해당 없음'}
                  </span>
                </div>
              </div>
            </div>
          )}

          {result.responseBody && (
            <div>
              <h4 className="font-bold text-xs text-slate-700 mb-1">응답 내용:</h4>
              <pre className="bg-slate-900 text-slate-200 p-4 rounded-lg text-xs font-mono max-h-72 overflow-auto">
                {result.responseBody}
              </pre>
            </div>
          )}
        </div>
      )}
    </div>
  );
};
