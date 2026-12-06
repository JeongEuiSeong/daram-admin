-- 배치 실행 이력에 잡이 보고한 업무 지표(예: 수신 건수, 저장 건수)를 JSON 으로 저장
-- success_count/fail_count 는 처리 단위(예: 지역) 기준이라 실제 레코드 규모를 알 수 없던 문제 해결
ALTER TABLE batch_job_executions ADD COLUMN metrics_json TEXT;
