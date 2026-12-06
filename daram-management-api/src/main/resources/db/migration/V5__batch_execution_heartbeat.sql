-- 실행 중 워커 하트비트(진행률 보고) 시각. Worker Lost 판정을 "시작 후 경과 시간"이 아니라
-- "마지막 생존 신호 이후 경과 시간"으로 하기 위해 사용 (장시간 정상 실행 오판 방지)
ALTER TABLE batch_job_executions ADD COLUMN last_heartbeat_at TIMESTAMP;
UPDATE batch_job_executions SET last_heartbeat_at = COALESCE(finished_at, started_at);
