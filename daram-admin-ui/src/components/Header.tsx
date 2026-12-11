import React from 'react';
import { EnvironmentType, Project } from '../types';
import { EffectiveProjectRole } from '../hooks/useProjectRole';
import { Globe } from 'lucide-react';

interface HeaderProps {
  projects: Project[];
  selectedProject: string;
  onSelectProject: (proj: string) => void;
  selectedEnv: EnvironmentType;
  onSelectEnv: (env: EnvironmentType) => void;
  role: EffectiveProjectRole;
}

export const Header: React.FC<HeaderProps> = ({
  projects,
  selectedProject,
  onSelectProject,
  selectedEnv,
  onSelectEnv,
  role,
}) => {
  return (
    <header className="h-16 bg-white border-b border-slate-200 px-6 flex items-center justify-between shrink-0 shadow-sm">
      <div className="flex items-center gap-4">
        <div className="flex items-center gap-2 text-sm text-slate-500">
          <Globe size={16} className="text-slate-500" />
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

        {role && (
          <span
            title="선택한 프로젝트에서의 내 역할"
            className={`px-2.5 py-1 rounded-full text-xs font-bold border ${
              role === 'SUPER_ADMIN'
                ? 'bg-purple-50 text-purple-700 border-purple-200'
                : role === 'OPERATOR'
                ? 'bg-indigo-50 text-indigo-700 border-indigo-200'
                : 'bg-slate-100 text-slate-600 border-slate-200'
            }`}
          >
            {role === 'SUPER_ADMIN' ? '최고관리자' : role === 'OPERATOR' ? '운영자' : '조회자'}
          </span>
        )}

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
                className={`px-3 py-1 rounded-md text-[13px] font-bold transition-all ${badgeColor}`}
              >
                {env}
              </button>
            );
          })}
        </div>
      </div>
    </header>
  );
};
