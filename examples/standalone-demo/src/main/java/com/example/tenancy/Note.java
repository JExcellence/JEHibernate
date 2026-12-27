package com.example.tenancy;

import de.jexcellence.jehibernate.entity.base.LongIdEntity;
import jakarta.persistence.Entity;
import org.hibernate.annotations.TenantId;

@Entity
public class Note extends LongIdEntity {

    /** Set by Hibernate on insert and added to every query. */
    @TenantId
    private String tenantId;
    private String text;

    protected Note() {
    }

    public Note(String text) {
        this.text = text;
    }

    public String getText() {
        return text;
    }
}
