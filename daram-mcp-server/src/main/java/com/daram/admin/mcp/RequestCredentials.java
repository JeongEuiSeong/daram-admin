package com.daram.admin.mcp;

/**
 * 요청 하나에만 쓰는 자격 정보. 요청 밖에 저장하지 않는다.
 *
 * @param key      호출자가 보낸 Bearer 키 원문
 * @param clientIp 관리 서버에 알릴 요청자 IP
 */
public record RequestCredentials(String key, String clientIp) {

    /** 키가 로그나 예외 메시지에 섞이지 않게 가린다. */
    @Override
    public String toString() {
        return "RequestCredentials[key=***, clientIp=" + clientIp + "]";
    }
}
