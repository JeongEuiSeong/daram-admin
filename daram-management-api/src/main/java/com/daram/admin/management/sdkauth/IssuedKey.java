package com.daram.admin.management.sdkauth;

/** 발급/교체 응답에서만 한 번 노출되는 원문 키. toString 은 원문을 가린다. */
public record IssuedKey(Long clientId, String clientName, String keyPrefix, String rawKey) {
    @Override
    public String toString() {
        return "IssuedKey[clientId=" + clientId + ", clientName=" + clientName
                + ", keyPrefix=" + keyPrefix + ", rawKey=***]";
    }
}
