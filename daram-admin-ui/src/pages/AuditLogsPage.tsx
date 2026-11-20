import React, { useEffect, useState } from 'react';
import { AuditLog, PageAccessLog } from '../types';
import { fetchAuditLogs, fetchPageAccessLogs } from '../api/client';
import { ShieldCheck, Eye, Clock, User, Globe, FileCode } from 'lucide-react';

export const AuditLogsPage: React.FC = () => {
  const [activeTab, setActiveTab] = useState<'MUTATION' | 'PAGE_ACCESS'>('MUTATION');
  const [auditLogs, setAuditLogs] = useState<AuditLog[]>([]);
  const [pageLogs, setPageLogs] = useState<PageAccessLog[]>([]);
  const [loading, setLoading] = useState(true);

  useEffect(() => {
    setLoading(true);
    if (activeTab === 'MUTATION') {
      fetchAuditLogs()
        .then(setAuditLogs)
        .catch(() => setAuditLogs([]))
        .finally(() => setLoading(false));
    } else {
      fetchPageAccessLogs()
        .then(setPageLogs)
        .catch(() => setPageLogs([]))
        .finally(() => setLoading(false));
    }
  }, [activeTab]);

  return (
    <div className="space-y-6">
      <div className="flex justify-between items-center">
        <div>
          <h2 className="text-xl font-bold text-slate-900 flex items-center gap-2">
            <ShieldCheck size={20} className="text-indigo-600" />
            금융권 보안 감사 이력 (Audit & Access Logs)
          </h2>
          <p className="text-sm text-slate-500">
            데이터 등록/수정/삭제 행위 및 운영자의 모든 화면 접근 이력이 실시간 불변(Immutable) 기록됩니다.
          </p>
        </div>

        {/* Tab Switcher */}
        <div className="bg-slate-100 p-1 rounded-xl flex gap-1 border border-slate-200">
          <button
            onClick={() => setActiveTab('MUTATION')}
            className={`px-3 py-1.5 rounded-lg text-xs font-bold transition-all ${
              activeTab === 'MUTATION'
                ? 'bg-white text-indigo-700 shadow-sm'
                : 'text-slate-600 hover:text-slate-900'
            }`}
          >
            데이터 변경/작업 감사로그
          </button>
          <button
            onClick={() => setActiveTab('PAGE_ACCESS')}
            className={`px-3 py-1.5 rounded-lg text-xs font-bold transition-all ${
              activeTab === 'PAGE_ACCESS'
                ? 'bg-white text-indigo-700 shadow-sm'
                : 'text-slate-600 hover:text-slate-900'
            }`}
          >
            화면 접근 이력 (Page Views)
          </button>
        </div>
      </div>

      {activeTab === 'MUTATION' ? (
        <div className="bg-white rounded-xl border border-slate-200 shadow-sm overflow-hidden">
          <table className="w-full text-left text-xs">
            <thead className="bg-slate-50 border-b border-slate-200 text-slate-500 uppercase tracking-wider font-semibold">
              <tr>
                <th className="px-6 py-3.5">발생 시각</th>
                <th className="px-6 py-3.5">작업 (Action)</th>
                <th className="px-6 py-3.5">대상 (Target)</th>
                <th className="px-6 py-3.5">작업자 (Operator)</th>
                <th className="px-6 py-3.5">상세 내용</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-100 text-slate-700">
              {auditLogs.length === 0 ? (
                <tr>
                  <td colSpan={5} className="px-6 py-10 text-center text-slate-400">
                    기록된 감사 로그가 없습니다.
                  </td>
                </tr>
              ) : (
                auditLogs.map((log) => (
                  <tr key={log.id} className="hover:bg-slate-50 transition-colors">
                    <td className="px-6 py-3.5 text-slate-500 font-mono text-[11px] whitespace-nowrap">
                      <div className="flex items-center gap-1.5">
                        <Clock size={12} className="text-slate-400" />
                        {new Date(log.createdAt).toLocaleString('ko-KR')}
                      </div>
                    </td>
                    <td className="px-6 py-3.5">
                      <span className="font-mono text-[11px] font-bold uppercase bg-indigo-50 text-indigo-700 px-2 py-0.5 rounded border border-indigo-100">
                        {log.action}
                      </span>
                    </td>
                    <td className="px-6 py-3.5 font-mono text-slate-600 font-semibold">
                      {log.targetType} ({log.targetId})
                    </td>
                    <td className="px-6 py-3.5 font-bold text-slate-900">
                      <div className="flex items-center gap-1">
                        <User size={13} className="text-slate-400" />
                        {log.operator}
                      </div>
                    </td>
                    <td className="px-6 py-3.5 text-slate-600 max-w-md truncate font-mono text-[11px]">
                      {log.detailJson || '-'}
                    </td>
                  </tr>
                ))
              )}
            </tbody>
          </table>
        </div>
      ) : (
        <div className="bg-white rounded-xl border border-slate-200 shadow-sm overflow-hidden">
          <table className="w-full text-left text-xs">
            <thead className="bg-slate-50 border-b border-slate-200 text-slate-500 uppercase tracking-wider font-semibold">
              <tr>
                <th className="px-6 py-3.5">접속 시각</th>
                <th className="px-6 py-3.5">접속자 (Username)</th>
                <th className="px-6 py-3.5">접근 메뉴 (Menu)</th>
                <th className="px-6 py-3.5">요청 경로 (URL Path)</th>
                <th className="px-6 py-3.5">접속 IP</th>
                <th className="px-6 py-3.5">브라우저 (User-Agent)</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-100 text-slate-700">
              {pageLogs.length === 0 ? (
                <tr>
                  <td colSpan={6} className="px-6 py-10 text-center text-slate-400">
                    기록된 화면 접근 로그가 없습니다.
                  </td>
                </tr>
              ) : (
                pageLogs.map((p) => (
                  <tr key={p.id} className="hover:bg-slate-50 transition-colors">
                    <td className="px-6 py-3.5 text-slate-500 font-mono text-[11px] whitespace-nowrap">
                      <div className="flex items-center gap-1.5">
                        <Clock size={12} className="text-slate-400" />
                        {new Date(p.createdAt).toLocaleString('ko-KR')}
                      </div>
                    </td>
                    <td className="px-6 py-3.5 font-bold text-slate-900">
                      <div className="flex items-center gap-1">
                        <User size={13} className="text-slate-400" />
                        {p.username}
                      </div>
                    </td>
                    <td className="px-6 py-3.5">
                      <span className="font-mono text-[11px] font-bold bg-slate-100 text-slate-800 px-2 py-0.5 rounded">
                        {p.menuCode || 'PAGE'}
                      </span>
                    </td>
                    <td className="px-6 py-3.5 font-mono text-indigo-600 font-semibold">{p.path}</td>
                    <td className="px-6 py-3.5 font-mono text-slate-600">
                      <div className="flex items-center gap-1">
                        <Globe size={12} className="text-slate-400" />
                        {p.clientIp || '127.0.0.1'}
                      </div>
                    </td>
                    <td className="px-6 py-3.5 text-slate-400 text-[11px] max-w-xs truncate" title={p.userAgent}>
                      {p.userAgent || '-'}
                    </td>
                  </tr>
                ))
              )}
            </tbody>
          </table>
        </div>
      )}
    </div>
  );
};
