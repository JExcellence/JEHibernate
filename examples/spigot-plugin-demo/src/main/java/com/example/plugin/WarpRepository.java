package com.example.plugin;

import de.jexcellence.jehibernate.repository.base.AbstractCachedRepository;
import jakarta.persistence.EntityManagerFactory;

import java.util.concurrent.ExecutorService;

/** Cached by name: warps are read often and rarely change. */
public class WarpRepository extends AbstractCachedRepository<Warp, Long, String> {

    public WarpRepository(ExecutorService executor, EntityManagerFactory emf) {
        super(executor, emf, Warp::getName);
    }
}
