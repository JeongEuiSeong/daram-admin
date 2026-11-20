import React from 'react';
import { EnvironmentType, Project } from '../types';
import { Globe, UserCheck } from 'lucide-react';

interface HeaderProps {
  projects: Project[];
  selectedProject: string;
  onSelectProject: (proj: string) => void;
  selectedEnv: EnvironmentType;
  onSelectEnv: (env: EnvironmentType) => void;
  operator: string;
  onChangeOperator: (op: string) => void;
}

export const Header: React.FC<HeaderProps> = ({
  projects,
  selectedProject,
  onSelectProject,
  selectedEnv,
  onSelectEnv,
  operator,
  onChangeOperator,
}) => {
  return (
    <header className="h-16 bg-white border-b border-slate-200 px-6 flex items-center justify-between shrink-0 shadow-sm">
      <div className="flex items-center gap-4">
        <div className="flex items-center gap-2 text-sm text-slate-500">
          <Globe size={16} className="text-slate-400" />
          <span className="font-semibold text-slate-700">프로젝트:</span>
        </div>
        <select
          value={selectedProject}
          onChange={(e) => onSelectProject(e.target.value)}
          className="border border-slate-300 rounded-md px-3 py-1.5 text-sm bg-white font-medium text-slate-800 focus:outline-none focus:ring-2 focus:ring-indigo-500"
        >
          {(Array.isArray(projects) ? projects : []).map((p) => (
            <option key={p.projectKey} value={p.projectKey}>
              {p.name} ({p.projectKey})
            </option>
          ))}
        </select>

        <div className="h-5 w-px bg-slate-300 mx-2" />

        <div className="flex items-center gap-1 bg-slate-100 p-1 rounded-lg">
          {(['DEV', 'QA', 'PROD'] as EnvironmentType[]).map((env) => {
            const active = selectedEnv === env;
            const badgeColor =
              env === 'PROD'
                ? active
                  ? 'bg-rose-600 text-white'
                  : 'text-rose-600 hover:bg-rose-50'
                : env === 'QA'
                ? active
                  ? 'bg-amber-600 text-white'
                  : 'text-amber-700 hover:bg-amber-50'
                : active
                ? 'bg-indigo-600 text-white'
                : 'text-slate-600 hover:bg-slate-200';

            return (
              <button
                key={env}
                onClick={() => onSelectEnv(env)}
                className={`px-3 py-1 rounded-md text-xs font-bold transition-all ${badgeColor}`}
              >
                {env}
              </button>
            );
          })}
        </div>
      </div>

      <div className="flex items-center gap-3">
        <div className="flex items-center gap-2 text-xs bg-slate-100 text-slate-700 px-3 py-1.5 rounded-full border border-slate-200">
          <UserCheck size={14} className="text-emerald-600" />
          <span>작업자:</span>
          <select
            value={operator}
            onChange={(e) => onChangeOperator(e.target.value)}
            className="bg-transparent font-semibold text-slate-900 border-none focus:outline-none cursor-pointer"
          >
            <option value="admin">Platform Admin (admin)</option>
            <option value="operator1">Operator (operator1)</option>
            <option value="approver1">PROD Approver (approver1)</option>
            <option value="viewer1">Viewer (viewer1)</option>
          </select>
        </div>
      </div>
    </header>
  );
};
