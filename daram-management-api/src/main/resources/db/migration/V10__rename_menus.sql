-- 메뉴 표시 이름을 운영자가 이해하기 쉬운 이름으로 변경 (menu_code 기준, 다른 컬럼은 변경하지 않음)
UPDATE menus SET menu_name = '현황' WHERE menu_code = 'DASHBOARD';
UPDATE menus SET menu_name = '외부 연동' WHERE menu_code = 'SYSTEM_API';
UPDATE menus SET menu_name = '설정 변경·배포' WHERE menu_code = 'DRAFT_PUBLISH';
UPDATE menus SET menu_name = '배포 이력·되돌리기' WHERE menu_code = 'SNAPSHOTS';
UPDATE menus SET menu_name = '기능 켜기/끄기' WHERE menu_code = 'FEATURE_FLAGS';
UPDATE menus SET menu_name = '운영 설정값' WHERE menu_code = 'SYSTEM_POLICIES';
UPDATE menus SET menu_name = '보안 키' WHERE menu_code = 'SECRETS';
UPDATE menus SET menu_name = '정기 작업' WHERE menu_code = 'BATCH_GOVERNANCE';
UPDATE menus SET menu_name = '호출 기록' WHERE menu_code = 'MONITORING';
UPDATE menus SET menu_name = '연동 테스트' WHERE menu_code = 'TEST_CONSOLE';
UPDATE menus SET menu_name = '작업 기록' WHERE menu_code = 'AUDIT_LOGS';
UPDATE menus SET menu_name = '사용자·권한' WHERE menu_code = 'USER_MANAGEMENT';
UPDATE menus SET menu_name = '프로젝트 관리' WHERE menu_code = 'PROJECT_MANAGEMENT';
