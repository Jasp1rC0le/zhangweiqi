package com.campusai.search;

import com.campusai.search.model.WebSearchResult;

import java.util.List;
import java.util.function.Consumer;

public record WebSearchOutcome(State state, List<WebSearchResult> sources) {
    public WebSearchOutcome {
        sources = sources == null ? List.of() : List.copyOf(sources);
    }

    public enum State {
        NOT_RUN, UNREPORTED, COMPLETED, UNAVAILABLE, PARTIAL;

        public State combine(State next) {
            if (next == NOT_RUN || next == UNREPORTED || next == this) {
                return this == NOT_RUN ? next : this;
            }
            if (this == NOT_RUN || this == UNREPORTED) return next;
            return PARTIAL;
        }
    }

    public static WebSearchOutcome notRun() {
        return new WebSearchOutcome(State.NOT_RUN, List.of());
    }

    public static WebSearchService observe(WebSearchService service, Consumer<State> observer) {
        return new WebSearchService() {
            @Override
            public List<WebSearchResult> search(String query) {
                return search(query, List.of());
            }

            @Override
            public List<WebSearchResult> search(String query, List<String> domains) {
                if (service instanceof WebSearchService.WithOutcome provider) {
                    var outcome = provider.lookup(query, domains);
                    observer.accept(outcome.state());
                    return outcome.sources();
                }
                // A legacy adapter's empty list contains no information about its request.
                observer.accept(State.UNREPORTED);
                return domains.isEmpty() ? service.search(query) : service.search(query, domains);
            }

            @Override
            public boolean isAvailable() {
                return service.isAvailable();
            }

            @Override
            public boolean permitsOfficialReads() {
                return service.permitsOfficialReads();
            }
        };
    }
}
