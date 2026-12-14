package com.govinc.statistics;

import com.govinc.authorization.AuthorizationService;
import com.govinc.authorization.UnauthorizedException;
import com.govinc.i18n.Messages;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Data of the statistics page. Like the page itself ({@code /statistics}), the API is only available to roles that
 * pass {@link AuthorizationService#canAccessStatistics()} (CR-007 C7-50): it reports on all assessments, so it must not
 * be readable by every authenticated user.
 */
@RestController
public class DashboardController {
    @Autowired
    private DashboardService dashboardService;
    @Autowired
    private AuthorizationService authorizationService;
    @Autowired
    private Messages msg;

    @GetMapping("/api/dashboard")
    public DashboardResponse dashboard() {
        if (!authorizationService.canAccessStatistics()) {
            throw new UnauthorizedException(msg.getOrDefault("srv.statistics.permAccess", "You do not have permission to view the statistics."));
        }
        return dashboardService.buildDashboard();
    }
}
