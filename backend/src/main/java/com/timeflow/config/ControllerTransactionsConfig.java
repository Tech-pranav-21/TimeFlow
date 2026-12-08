package com.timeflow.config;

import org.springframework.context.annotation.Configuration;

/**
 * Previously registered a blanket {@code @RestController} transaction advisor. Removed in P1B so
 * non-database endpoints, BCrypt verification/hashing, and external I/O do not hold JDBC
 * connections; atomic controller operations declare explicit {@code @Transactional} boundaries.
 */
@Configuration
public class ControllerTransactionsConfig {
}
