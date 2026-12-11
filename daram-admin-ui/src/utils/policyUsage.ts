import { PolicyClientUsage, PolicyUsageResponse } from '../types';

export type ClientPolicyState = 'UNKNOWN' | 'OK' | 'ISSUES';

/** 보고가 없으면 UNKNOWN, 누락/기본값 폴백이 하나라도 있으면 ISSUES, 아니면 OK. */
export function clientPolicyState(c: PolicyClientUsage | undefined): ClientPolicyState {
  if (!c || c.reportingInstances === 0) return 'UNKNOWN';
  if (c.missingKeys.length > 0 || c.fallbackKeys.length > 0) return 'ISSUES';
  return 'OK';
}

/** 해당 정책 키를 선언한 서비스 이름 목록. */
export function clientsUsingPolicy(usage: PolicyUsageResponse | null, policyKey: string): string[] {
  if (!usage) return [];
  return usage.clients.filter((c) => c.declaredKeys.includes(policyKey)).map((c) => c.clientName);
}
