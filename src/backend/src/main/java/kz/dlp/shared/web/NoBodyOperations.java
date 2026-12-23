package kz.dlp.shared.web;

import java.lang.reflect.Method;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.webmvc.autoconfigure.WebMvcRegistrations;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.ResolvableType;
import org.springframework.http.HttpEntity;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * An operation that answers without a body does not check the {@code Accept} header.
 *
 * <p>The generated interfaces put every media type of an operation's responses into {@code produces}. When the
 * success of an operation has no body, only {@code application/problem+json} of its errors is left, and Spring MVC
 * refuses with 406, before the operation runs, a request that accepts only {@code application/json}: what the cabinet
 * sends (the Mini App sends no {@code Accept} header, so fetch asks for any type). RFC 9110, section 12.5.1, lets a
 * server disregard {@code Accept} instead of answering 406; with no body there is nothing to choose, so these
 * operations drop the condition. Errors are still problem details.
 */
@Configuration(proxyBeanMethods = false)
class NoBodyOperations implements WebMvcRegistrations {

    @Override
    public RequestMappingHandlerMapping getRequestMappingHandlerMapping() {
        return new RequestMappingHandlerMapping() {
            @Override
            protected @Nullable RequestMappingInfo getMappingForMethod(Method method, Class<?> handlerType) {
                RequestMappingInfo info = super.getMappingForMethod(method, handlerType);
                return info != null && answersWithoutBody(method) ? info.mutate().produces().build() : info;
            }
        };
    }

    /** {@code void}, {@code ResponseEntity<Void>} or another {@code HttpEntity<Void>}. */
    static boolean answersWithoutBody(Method method) {
        if (method.getReturnType() == void.class) {
            return true;
        }
        ResolvableType type = ResolvableType.forMethodReturnType(method);
        return HttpEntity.class.isAssignableFrom(type.toClass())
                && type.as(HttpEntity.class).getGeneric(0).resolve() == Void.class;
    }
}
