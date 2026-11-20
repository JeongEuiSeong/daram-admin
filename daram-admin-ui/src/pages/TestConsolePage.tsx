import React, { useState } from 'react';
import { executeAgentTest } from '../api/client';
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
        <h2 className="text-xl font-bold text-slate-900">API Test Console (격리된 Test Agent 경유)</h2>
        <p className="text-sm text-slate-500">
          실제 프로젝트 망/폐쇄망에 배치된 Test Agent를 통해 외부 API의 연결성(DNS/TCP/TLS) 및 호출 결과를 사전에 검증합니다.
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
            <button
              type="submit"
              disabled={loading}
              className="px-5 py-2 bg-indigo-600 hover:bg-indigo-700 text-white rounded-lg text-xs font-bold flex items-center gap-2 shadow-sm disabled:opacity-50"
            >
              <Play size={14} />
              {loading ? '테스트 실행 중...' : 'Test Agent로 실행'}
            </button>
          </div>

          {(method === 'POST' || method === 'PUT') && (
            <div>
              <label className="block text-xs font-bold text-slate-700 mb-1">Request Body (JSON):</label>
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
                {result.success ? `SUCCESS (${result.statusCode})` : 'FAILED'}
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
                Test Agent 네트워크 진단 결과:
              </h4>
              <div className="grid grid-cols-3 gap-2 font-mono">
                <div>
                  <span className="text-slate-400">DNS 해석:</span>{' '}
                  <span className={result.diagnostic.dnsResolved ? 'text-emerald-600 font-bold' : 'text-rose-600'}>
                    {result.diagnostic.dnsResolved ? `OK (${result.diagnostic.dnsDurationMs}ms)` : 'FAIL'}
                  </span>
                </div>
                <div>
                  <span className="text-slate-400">TCP 연결:</span>{' '}
                  <span className={result.diagnostic.tcpConnected ? 'text-emerald-600 font-bold' : 'text-rose-600'}>
                    {result.diagnostic.tcpConnected ? `OK (${result.diagnostic.tcpDurationMs}ms)` : 'FAIL'}
                  </span>
                </div>
                <div>
                  <span className="text-slate-400">TLS 핸드셰이크:</span>{' '}
                  <span className={result.diagnostic.tlsSuccess ? 'text-emerald-600 font-bold' : 'text-slate-400'}>
                    {result.diagnostic.tlsSuccess ? `OK (${result.diagnostic.tlsDurationMs}ms)` : 'N/A'}
                  </span>
                </div>
              </div>
            </div>
          )}

          {result.responseBody && (
            <div>
              <h4 className="font-bold text-xs text-slate-700 mb-1">Response Body:</h4>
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
