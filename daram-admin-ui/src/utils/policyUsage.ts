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

export interface DraftPolicyWarning {
  clientName: string;
  policyKey: string;
  kind: 'REMOVED_BY_DRAFT' | 'ALREADY_MISSING';
}

function policyKeysOf(json: string | null): Set<string> | null {
  if (json === null) return new Set();
  try {
    const parsed = JSON.parse(json);
    const list = Array.isArray(parsed?.systemPolicies) ? parsed.systemPolicies : [];
    return new Set(list.map((p: any) => p?.policyKey).filter((k: unknown): k is string => typeof k === 'string'));
  } catch {
    return null;
  }
}

/**
 * Draft에 없는데 라이브 서비스가 선언한 정책 키를 찾는다.
 * published에 있던 키면 REMOVED_BY_DRAFT, 원래 없던 키면 ALREADY_MISSING. JSON 파싱 실패 시 [].
 * 예시:
 *  - published [A], draft [A2], declared [A] -> [{A, REMOVED_BY_DRAFT}]
 *  - published [], draft [], declared [X]    -> [{X, ALREADY_MISSING}]
 *  - published [A], draft [A], declared [A]  -> []
 *  - draft "{"                               -> []
 */
export function computeDraftPolicyWarnings(
  usage: PolicyUsageResponse,
  publishedJson: string | null,
  draftJson: string
): DraftPolicyWarning[] {
  const draftKeys = policyKeysOf(draftJson);
  const publishedKeys = policyKeysOf(publishedJson) ?? new Set<string>();
  if (!draftKeys) return [];
  const out: DraftPolicyWarning[] = [];
  for (const c of usage.clients) {
    for (const key of c.declaredKeys) {
      if (draftKeys.has(key)) continue;
      out.push({
        clientName: c.clientName,
        policyKey: key,
        kind: publishedKeys.has(key) ? 'REMOVED_BY_DRAFT' : 'ALREADY_MISSING',
      });
    }
  }
  return out.sort((a, b) => a.clientName.localeCompare(b.clientName) || a.policyKey.localeCompare(b.policyKey));
}
