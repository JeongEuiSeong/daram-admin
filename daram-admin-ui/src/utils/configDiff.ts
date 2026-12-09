/**
 * Draft 와 최신 배포 스냅샷의 설정 JSON 을 비교해 "무엇이 바뀌었나"를 사람이 읽을 수 있는 변경 목록으로 만든다.
 * - 배열은 식별자 필드(systemId, apiId, flagKey 등)로 매칭해 순서 변경을 변경으로 오인하지 않는다.
 * - 한쪽에만 있는 엔티티는 하위 필드를 펼치지 않고 "추가/삭제" 한 줄로 요약한다.
 */

export type ChangeKind = 'ADDED' | 'REMOVED' | 'CHANGED';

export interface ConfigChange {
  kind: ChangeKind;
  /** 최상위 섹션 키 (externalSystems, featureFlags, systemPolicies ...) */
  section: string;
  /** 사람이 읽는 경로. 예: ["molit-openapi", "default", "apt-sale-trade-dev", "resilienceConfig.readTimeoutMs"] */
  path: string[];
  before?: unknown;
  after?: unknown;
}

/** 배포 시점마다 달라지는 메타데이터 — 내용 변경이 아니므로 비교에서 제외 */
const IGNORED_TOP_LEVEL_KEYS = new Set([
  'snapshotId', 'version', 'publishedAt', 'publishedBy', 'snapshotHash',
  // Draft 자체의 식별 정보 — 같은 프로젝트/환경끼리 비교하므로 항상 동일
  'projectId', 'environment',
]);

/** 배열 원소를 매칭할 때 쓰는 식별자 필드 (앞에 있을수록 우선) */
const IDENTITY_KEYS = ['systemId', 'groupId', 'apiId', 'flagKey', 'policyKey', 'jobKey', 'refId', 'id', 'key'];

export const SECTION_LABELS: Record<string, string> = {
  externalSystems: '외부 시스템 & API',
  featureFlags: 'Feature Flags',
  systemPolicies: 'System Policies',
};

const isPlainObject = (v: unknown): v is Record<string, unknown> =>
  typeof v === 'object' && v !== null && !Array.isArray(v);

const identityKeyOf = (items: unknown[]): string | null => {
  if (items.length === 0 || !items.every(isPlainObject)) return null;
  return (
    IDENTITY_KEYS.find((k) =>
      items.every((item) => {
        const v = (item as Record<string, unknown>)[k];
        return typeof v === 'string' || typeof v === 'number';
      }),
    ) ?? null
  );
};

const stableStringify = (v: unknown): string => {
  if (Array.isArray(v)) return `[${v.map(stableStringify).join(',')}]`;
  if (isPlainObject(v)) {
    return `{${Object.keys(v)
      .sort()
      .map((k) => `${JSON.stringify(k)}:${stableStringify(v[k])}`)
      .join(',')}}`;
  }
  return JSON.stringify(v);
};

/** null/undefined/빈 객체/빈 배열은 "값 없음"으로 동일 취급 (직렬화 차이로 생기는 가짜 변경 방지) */
const isEmptyValue = (v: unknown) =>
  v === null || v === undefined || (Array.isArray(v) && v.length === 0) || (isPlainObject(v) && Object.keys(v).length === 0);

export const entityLabel = (v: unknown): string | null => {
  if (!isPlainObject(v)) return null;
  const name = typeof v.name === 'string' ? v.name : null;
  return name;
};

function diffValue(before: unknown, after: unknown, section: string, path: string[], out: ConfigChange[]) {
  if (isEmptyValue(before) && isEmptyValue(after)) return;

  // 엔티티 목록이 처음 생기거나 통째로 사라진 경우에도 원소 단위로 추가/삭제를 보여 준다
  if (Array.isArray(after) && isEmptyValue(before)) before = [];
  if (Array.isArray(before) && isEmptyValue(after)) after = [];

  if (Array.isArray(before) && Array.isArray(after)) {
    const idKey = identityKeyOf([...before, ...after]);
    if (idKey) {
      // 컬렉션 이름(apiGroups, apis ...)은 경로에서 생략하고 식별자만 남긴다: molit-openapi › default › apt-trade
      path = path.slice(0, -1);
      const toMap = (arr: unknown[]) =>
        new Map(arr.map((item) => [String((item as Record<string, unknown>)[idKey]), item]));
      const beforeMap = toMap(before);
      const afterMap = toMap(after);
      for (const [id, item] of afterMap) {
        if (!beforeMap.has(id)) out.push({ kind: 'ADDED', section, path: [...path, id], after: item });
      }
      for (const [id, item] of beforeMap) {
        if (!afterMap.has(id)) out.push({ kind: 'REMOVED', section, path: [...path, id], before: item });
      }
      for (const [id, item] of afterMap) {
        if (beforeMap.has(id)) diffValue(beforeMap.get(id), item, section, [...path, id], out);
      }
      return;
    }
    if (stableStringify(before) !== stableStringify(after)) {
      out.push({ kind: 'CHANGED', section, path, before, after });
    }
    return;
  }

  if (isPlainObject(before) && isPlainObject(after)) {
    const keys = new Set([...Object.keys(before), ...Object.keys(after)]);
    for (const key of keys) {
      diffValue(before[key], after[key], section, [...path, key], out);
    }
    return;
  }

  if (isEmptyValue(before) && !isEmptyValue(after)) {
    out.push({ kind: 'ADDED', section, path, after });
  } else if (!isEmptyValue(before) && isEmptyValue(after)) {
    out.push({ kind: 'REMOVED', section, path, before });
  } else if (stableStringify(before) !== stableStringify(after)) {
    out.push({ kind: 'CHANGED', section, path, before, after });
  }
}

/**
 * @param publishedJson 최신 배포 스냅샷의 contentJson (배포 이력이 없으면 null)
 * @param draftJson 현재 Draft 의 contentJson
 */
export function diffConfig(publishedJson: string | null, draftJson: string): ConfigChange[] {
  const before = publishedJson ? (JSON.parse(publishedJson) as Record<string, unknown>) : {};
  const after = JSON.parse(draftJson) as Record<string, unknown>;
  const out: ConfigChange[] = [];
  const sections = new Set([...Object.keys(before), ...Object.keys(after)]);
  for (const section of sections) {
    if (IGNORED_TOP_LEVEL_KEYS.has(section)) continue;
    diffValue(before[section], after[section], section, [], out);
  }
  return out;
}

export function formatValue(v: unknown): string {
  if (v === null || v === undefined) return '(없음)';
  if (typeof v === 'string') return v === '' ? '""' : v;
  if (typeof v === 'number' || typeof v === 'boolean') return String(v);
  const json = JSON.stringify(v);
  return json.length > 120 ? `${json.slice(0, 117)}...` : json;
}
