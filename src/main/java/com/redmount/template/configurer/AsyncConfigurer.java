package com.redmount.template.configurer;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.Executor;
import java.util.concurrent.ThreadPoolExecutor;

@Configuration
public class AsyncConfigurer {
    private int corePoolSize = 10;
    private int maxPoolSize = 200;
    /**
     * 队列容量原为 10, 突发时 @Async 任务会被 AbortPolicy 直接拒绝.
     * 放大队列并改用 CallerRunsPolicy, 让任务在调用线程里排队执行, 至少不会丢.
     */
    private int queueCapacity = 1000;
    @Bean
    public Executor taskExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(corePoolSize);
        executor.setMaxPoolSize(maxPoolSize);
        executor.setQueueCapacity(queueCapacity);
        executor.setThreadNamePrefix("async-task-");
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.CallerRunsPolicy());
        executor.initialize();
        return executor;
    }
}