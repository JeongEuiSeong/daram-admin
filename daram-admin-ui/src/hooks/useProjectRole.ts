import { useMemo } from 'react';
import { AuthSessionUser, ProjectRole } from '../types';

export type EffectiveProjectRole = ProjectRole | 'SUPER_ADMIN' | null;

/** 세션과 선택된 프로젝트로부터 유효 역할과 쓰기 가능 여부를 계산한다. */
export function useProjectRole(
  session: AuthSessionUser | null,
  projectKey: string | null | undefined
): { role: EffectiveProjectRole; canWrite: boolean } {
  return useMemo(() => {
    if (!session) return { role: null, canWrite: false };
    if (session.role === 'SUPER_ADMIN') return { role: 'SUPER_ADMIN', canWrite: true };
    const role = (projectKey && session.projectRoles?.[projectKey]) || null;
    return { role, canWrite: role === 'OPERATOR' };
  }, [session, projectKey]);
}
