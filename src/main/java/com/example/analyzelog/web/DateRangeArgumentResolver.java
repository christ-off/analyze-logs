package com.example.analyzelog.web;

import com.example.analyzelog.model.DateRange;
import org.springframework.core.MethodParameter;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

/** Binds a {@link DateRange} controller argument from the required {@code from} and {@code to} parameters. */
class DateRangeArgumentResolver implements HandlerMethodArgumentResolver {

    @Override
    public boolean supportsParameter(MethodParameter parameter) {
        return DateRange.class.equals(parameter.getParameterType());
    }

    @Override
    public DateRange resolveArgument(MethodParameter parameter, ModelAndViewContainer mavContainer,
                                     NativeWebRequest request, WebDataBinderFactory binderFactory)
            throws MissingServletRequestParameterException {
        return DateRange.fromParams(required(request, "from"), required(request, "to"));
    }

    private static String required(NativeWebRequest request, String name) throws MissingServletRequestParameterException {
        String value = request.getParameter(name);
        if (value == null) throw new MissingServletRequestParameterException(name, "String");
        return value;
    }
}
