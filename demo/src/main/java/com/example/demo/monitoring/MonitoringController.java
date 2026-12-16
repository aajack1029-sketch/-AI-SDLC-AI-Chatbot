package com.example.demo.monitoring;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 系統監控 API：只有主管可以看 (見 SecurityConfig)，內容只有統計，沒有問題或回答內容。 */
@RestController
@RequestMapping("/api/v1/monitoring")
public class MonitoringController {

    private final MonitoringService monitoringService;

    public MonitoringController(MonitoringService monitoringService) {
        this.monitoringService = monitoringService;
    }

    @GetMapping(value = "/summary", produces = "application/json;charset=UTF-8")
    public MonitoringService.Summary summary() {
        return monitoringService.summary();
    }
}
