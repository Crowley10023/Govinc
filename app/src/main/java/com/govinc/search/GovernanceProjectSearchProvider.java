package com.govinc.search;

import com.govinc.authorization.AuthorizationService;
import com.govinc.governance.GovernanceProjectRepository;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/** Governance projects by name; only for users with governance access. */
@Component
class GovernanceProjectSearchProvider implements SearchProvider {

    private final GovernanceProjectRepository repository;
    private final AuthorizationService authorization;

    GovernanceProjectSearchProvider(GovernanceProjectRepository repository, AuthorizationService authorization) {
        this.repository = repository;
        this.authorization = authorization;
    }

    @Override public String type() { return "governanceProjects"; }
    @Override public String groupLabelKey() { return "search.group.governanceProjects"; }
    @Override public String icon() { return "target"; }
    @Override public int order() { return 50; }

    @Override
    public boolean isAvailable() {
        return authorization.canAccessGovernance();
    }

    @Override
    public List<SearchHit> search(SearchQuery query, int maxHits) {
        List<SearchHit> candidates = new ArrayList<>();
        for (GovernanceProjectRepository.SearchRow row : repository.findSearchRows()) {
            int score = query.score(row.getName());
            if (score < 0) continue;
            candidates.add(new SearchHit(String.valueOf(row.getId()), row.getName(), null,
                    "/governance/projects/" + row.getId(), score));
        }
        return SearchRanking.top(candidates, maxHits, null);
    }

    @Override
    public String listUrl(String query) {
        return "/governance/projects";
    }
}
