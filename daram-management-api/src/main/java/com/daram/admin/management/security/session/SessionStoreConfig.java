package com.daram.admin.management.security.session;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.BeanClassLoaderAware;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.convert.converter.Converter;
import org.springframework.core.convert.support.GenericConversionService;
import org.springframework.core.serializer.support.DeserializingConverter;
import org.springframework.core.serializer.support.SerializingConverter;

/**
 * Spring Session JDBC 의 세션 값 변환 설정.
 *
 * <p>JdbcHttpSessionConfiguration 은 {@code @Qualifier("springSessionConversionService")} 빈이 있으면 그것으로
 * 세션 속성을 직렬화/역직렬화한다. 기본 변환은 역직렬화에 실패하면 예외를 던져 요청이 500 이 되므로,
 * 배포 전 형식(클래스 변경 등)이나 손상된 값은 {@code null}(속성 없음)로 읽어 "세션 없음" → 401 로 처리되게 한다.
 * 쓰기({@code Object → byte[]})는 기본 {@link SerializingConverter} 그대로다.
 */
@Slf4j
@Configuration(proxyBeanMethods = false)
public class SessionStoreConfig implements BeanClassLoaderAware {

    public static final String CONVERSION_SERVICE_BEAN = "springSessionConversionService";

    private ClassLoader classLoader;

    @Override
    public void setBeanClassLoader(ClassLoader classLoader) {
        this.classLoader = classLoader;
    }

    @Bean(CONVERSION_SERVICE_BEAN)
    public GenericConversionService springSessionConversionService() {
        GenericConversionService service = new GenericConversionService();
        service.addConverter(Object.class, byte[].class, new SerializingConverter());
        service.addConverter(byte[].class, Object.class, new LenientDeserializingConverter(classLoader));
        return service;
    }

    /** 역직렬화 실패 시 예외 대신 null. 세션 ID·속성 값은 로그에 남기지 않는다. */
    static final class LenientDeserializingConverter implements Converter<byte[], Object> {

        private final DeserializingConverter delegate;

        LenientDeserializingConverter(ClassLoader classLoader) {
            this.delegate = new DeserializingConverter(classLoader);
        }

        @Override
        public Object convert(byte[] source) {
            try {
                return delegate.convert(source);
            } catch (RuntimeException e) {
                log.warn("[세션 값 읽기 실패] 읽을 수 없는 세션 속성을 무시합니다: {}", e.getClass().getSimpleName());
                return null;
            }
        }
    }
}
