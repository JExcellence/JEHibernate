package de.jexcellence.library;

import de.jexcellence.jehibernate.entity.base.StringIdEntity;
import jakarta.persistence.Entity;

/** Assigned-id entity. */
@Entity
public class Shelf extends StringIdEntity {

    private String room;

    protected Shelf() {
    }

    public Shelf(String id, String room) {
        setId(id);
        this.room = room;
    }

    public String getRoom() {
        return room;
    }

    public void setRoom(String room) {
        this.room = room;
    }
}
