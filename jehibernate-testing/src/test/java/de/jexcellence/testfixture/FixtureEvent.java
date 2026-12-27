package de.jexcellence.testfixture;

import de.jexcellence.jehibernate.entity.base.UuidEntity;
import de.jexcellence.jehibernate.repository.base.AbstractCrudRepository;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Table;

import java.util.UUID;
import java.util.concurrent.ExecutorService;

@Entity
@Table(name = "fixture_event")
public class FixtureEvent extends UuidEntity {

    private String name;
    private int priority;

    protected FixtureEvent() {
    }

    public FixtureEvent(String name, int priority) {
        this.name = name;
        this.priority = priority;
    }

    public String getName() {
        return name;
    }

    public int getPriority() {
        return priority;
    }

    public void setPriority(int priority) {
        this.priority = priority;
    }
}

class FixtureEventRepository extends AbstractCrudRepository<FixtureEvent, UUID> {
    FixtureEventRepository(ExecutorService executor, EntityManagerFactory emf) {
        super(executor, emf);
    }
}
