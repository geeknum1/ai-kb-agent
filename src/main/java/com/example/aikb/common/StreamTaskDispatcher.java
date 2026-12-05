package com.example.aikb.common;

import com.example.aikb.auth.AuthContext;
import com.example.aikb.auth.AuthUser;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.Executor;

/**
 * 流式任务调度器：把请求线程的 MDC（含 requestId）与登录用户传递到执行线程。
 */
@Component
public class StreamTaskDispatcher {

    private final Executor executor;

    public StreamTaskDispatcher(@Qualifier("streamExecutor") Executor executor) {
        this.executor = executor;
    }

    public void submit(Runnable task) {
        Map<String, String> context = MDC.getCopyOfContextMap();
        AuthUser authUser = AuthContext.get();
        executor.execute(() -> {
            Map<String, String> previous = MDC.getCopyOfContextMap();
            if (context != null) {
                MDC.setContextMap(context);
            }
            if (authUser != null) {
                AuthContext.set(authUser);
            }
            try {
                task.run();
            } finally {
                if (previous != null) {
                    MDC.setContextMap(previous);
                } else {
                    MDC.clear();
                }
                AuthContext.clear();
            }
        });
    }
}
