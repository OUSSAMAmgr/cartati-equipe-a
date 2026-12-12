package com.cartati.acquirer.switching;

import java.util.function.Predicate;

/**
 * Exceptions comptées comme échecs par le circuit breaker (resilience4j {@code record-failure-predicate}) :
 * tout sauf un refus fonctionnel (4xx) du switch, qui prouve au contraire qu'il répond.
 */
public class SwitchFailurePredicate implements Predicate<Throwable> {

    @Override
    public boolean test(Throwable throwable) {
        return !(throwable instanceof SwitchCallException e) || e.isSwitchFailure();
    }
}
