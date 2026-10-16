package com.college.demo;

/** One idempotent unit of synthetic demo data. Steps run in {@link #order()} and are recorded once applied. */
public interface DemoSeedStep {

    String name();

    int order();

    void apply(SeedSupport seed);
}
