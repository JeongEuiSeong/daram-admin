ALTER TABLE configuration_drafts ADD COLUMN requested_by VARCHAR(64);
-- 레거시 승인 대기 건: 종전에는 요청 시 created_by 가 요청자로 덮어써졌으므로 requested_by 로 옮겨 요청자 차단/표시를 유지한다.
UPDATE configuration_drafts SET requested_by = created_by WHERE status = 'PENDING_APPROVAL';
