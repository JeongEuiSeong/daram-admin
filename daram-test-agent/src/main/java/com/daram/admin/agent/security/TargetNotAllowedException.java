package com.daram.admin.agent.security;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

@ResponseStatus(value = HttpStatus.FORBIDDEN, reason = "허용 목록에 없는 대상입니다.")
public class TargetNotAllowedException extends RuntimeException {
}
