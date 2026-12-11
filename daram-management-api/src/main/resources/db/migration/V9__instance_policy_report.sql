-- SDK 하트비트가 보고하는 정책 키 이름 목록(JSON 배열 문자열). NULL = 보고 없음(구버전 SDK 등).
ALTER TABLE runtime_instances ADD COLUMN declared_policy_keys TEXT NULL;
ALTER TABLE runtime_instances ADD COLUMN fallback_policy_keys TEXT NULL;
