package com.pms.finance.platform.web;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;

/**
 * After-commit work (documents, E-VAT signing, wallet charges, live updates) runs asynchronously
 * through Spring Modulith's {@code @ApplicationModuleListener}, recorded in the event publication
 * registry so it is retried after a failure or restart.
 */
@Configuration
@EnableAsync
public class AsyncConfig {
}
