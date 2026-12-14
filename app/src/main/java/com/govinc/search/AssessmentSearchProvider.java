package com.govinc.search;

import com.govinc.assessment.AssessmentRepository;
import com.govinc.authorization.AuthorizationService;
import com.govinc.i18n.Messages;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Assessments by name, org unit and catalog; a user only finds assessments he or she may open ({@code canAccessAssessment}). */
@Component
class AssessmentSearchProvider implements SearchProvider {

    private final AssessmentRepository repository;
    private final AuthorizationService authorization;
    private final Messages msg;

    AssessmentSearchProvider(AssessmentRepository repository, AuthorizationService authorization, Messages msg) {
        this.repository = repository;
        this.authorization = authorization;
        this.msg = msg;
    }

    @Override public String type() { return "assessments"; }
    @Override public String groupLabelKey() { return "search.group.assessments"; }
    @Override public String icon() { return "clipboard"; }
    @Override public int order() { return 10; }

    @Override
    public boolean isAvailable() {
        return authorization.canViewAssessmentList();
    }

    @Override
    public List<SearchHit> search(SearchQuery query, int maxHits) {
        List<SearchHit> candidates = new ArrayList<>();
        for (AssessmentRepository.SearchRow row : repository.findSearchRows()) {
            int score = query.score(row.getName(), row.getOrgUnitName(), row.getCatalogName());
            if (score < 0) continue;
            String status = row.getStatus() == null ? null : msg.get("assessment.status." + row.getStatus().name());
            String subtitle = Stream.of(row.getOrgUnitName(), row.getCatalogName(), status)
                    .filter(s -> s != null && !s.isBlank()).collect(Collectors.joining(" · "));
            candidates.add(new SearchHit(String.valueOf(row.getId()), row.getName(), subtitle,
                    "/assessment/" + row.getId(), score));
        }
        // the per-object rule is only evaluated for the hits that would be shown
        return SearchRanking.top(candidates, maxHits, hit -> authorization.canAccessAssessment(Long.valueOf(hit.id())));
    }

    @Override
    public String listUrl(String query) {
        return "/assessment/list?q=" + query;
    }
}
