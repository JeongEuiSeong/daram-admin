package com.example.receiver.auth;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ClientSystemInfo {
    private String clientId;       // 클라이언트 고유 식별자 (예: client-pg-01)
    private String name;           // 클라이언트 시스템 명칭 (예: 나이스페이 결제)
    private String authType;       // 허용 인증 방식 (BASIC, API_KEY, BEARER)
    @Builder.Default
    private boolean enabled = true;// 활성화 여부
    @Builder.Default
    private int rateLimitTps = 100;// 허용 TPS

    // 복수 시크릿 키 관리 (무중단 로테이션 지원)
    @Builder.Default
    private List<ClientSecretItem> secrets = new CopyOnWriteArrayList<>();

    public List<ClientSecretItem> getActiveSecrets() {
        if (secrets == null) return List.of();
        return secrets.stream()
                .filter(ClientSecretItem::isActive)
                .toList();
    }

    public void addSecret(ClientSecretItem secretItem) {
        if (this.secrets == null) {
            this.secrets = new CopyOnWriteArrayList<>();
        }
        this.secrets.add(secretItem);
    }

    public boolean disableSecret(String keyId) {
        if (secrets == null) return false;
        for (ClientSecretItem item : secrets) {
            if (item.getKeyId().equals(keyId)) {
                item.setStatus(ClientSecretItem.SecretStatus.DISABLED);
                return true;
            }
        }
        return false;
    }
}
