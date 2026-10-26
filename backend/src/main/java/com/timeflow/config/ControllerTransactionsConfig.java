package com.timeflow.config;

import org.springframework.aop.Advisor;
import org.springframework.aop.support.DefaultPointcutAdvisor;
import org.springframework.aop.support.annotation.AnnotationMatchingPointcut;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.web.bind.annotation.RestController;

/** Applies a write transaction to controller methods that use EntityManager directly. */
@Configuration
public class ControllerTransactionsConfig {
  @Bean
  Advisor controllerTransactions(PlatformTransactionManager manager) {
    TransactionInterceptor interceptor = new TransactionInterceptor(manager, new java.util.Properties() {{ put("*", "PROPAGATION_REQUIRED"); }});
    return new DefaultPointcutAdvisor(new AnnotationMatchingPointcut(RestController.class, true), interceptor);
  }
}
