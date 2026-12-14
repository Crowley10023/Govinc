package com.govinc.process.web;

import com.govinc.process.ProcessFeatureService;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

import java.io.IOException;

/**
 * The pages of the security process editor. They only render the shell; all data is loaded through the
 * {@code /api/process-*} endpoints. 404 while the feature is off; ADMIN and ISM only (URL security).
 */
@Controller
public class ProcessPageController {

    @Autowired
    private ProcessFeatureService feature;

    @GetMapping("/security-process")
    public String list(HttpServletResponse response) throws IOException {
        return page("process-list", response);
    }

    @GetMapping("/security-process/runs")
    public String runs(HttpServletResponse response) throws IOException {
        return page("process-runs", response);
    }

    @GetMapping("/security-process/{id}")
    public String editor(@PathVariable Long id, Model model, HttpServletResponse response) throws IOException {
        model.addAttribute("processId", id);
        return page("process-editor", response);
    }

    private String page(String view, HttpServletResponse response) throws IOException {
        if (!feature.isEnabled()) {
            response.sendError(HttpServletResponse.SC_NOT_FOUND);
            return null;
        }
        return view;
    }
}
