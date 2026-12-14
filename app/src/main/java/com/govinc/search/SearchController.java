package com.govinc.search;

import com.govinc.authorization.AuthorizationService;
import com.govinc.i18n.Messages;
import com.govinc.user.User;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** GET /api/search?q=...&limit=... - grouped, authorization-filtered results for the navigation search. */
@RestController
@RequestMapping("/api/search")
public class SearchController {

    private final SearchService searchService;
    private final SearchRateLimiter rateLimiter;
    private final AuthorizationService authorizationService;
    private final Messages msg;

    public SearchController(SearchService searchService, SearchRateLimiter rateLimiter,
                            AuthorizationService authorizationService, Messages msg) {
        this.searchService = searchService;
        this.rateLimiter = rateLimiter;
        this.authorizationService = authorizationService;
        this.msg = msg;
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<?> search(@RequestParam(name = "q", defaultValue = "") String q,
                                    @RequestParam(name = "limit", required = false) Integer limit,
                                    HttpServletRequest request) {
        User user = authorizationService.getCurrentUser();
        if (user == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("error", "unauthenticated"));
        }
        if (q.length() > searchService.maxLength()) {
            return ResponseEntity.badRequest().body(Map.of("error", msg.getOrDefault("srv.search.tooLong", "The search term is too long.")));
        }
        String key = user.getId() != null ? "user:" + user.getId() : "addr:" + request.getRemoteAddr();
        if (!rateLimiter.tryAcquire(key)) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                    .body(Map.of("error", msg.getOrDefault("srv.search.rateLimited", "Too many search requests. Please wait a moment.")));
        }
        return ResponseEntity.ok(searchService.search(searchService.parse(q), limit));
    }
}
