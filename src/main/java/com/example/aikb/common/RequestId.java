package com.example.aikb.common;

import org.slf4j.MDC;

public final class RequestId {

    public static final String MDC_KEY = "requestId";
    public static final String HEADER = "X-Request-Id";

    private RequestId() {
    }

    public static String current() {
        String value = MDC.get(MDC_KEY);
        return value == null ? "-" : value;
    }
}
