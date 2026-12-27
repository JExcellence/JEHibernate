package de.jexcellence.library;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;

/** Deliberately not {@code Identifiable}, with an id attribute that is not called {@code id}. */
@Entity
public class Genre {

    @Id
    private String code;
    private String label;

    protected Genre() {
    }

    public Genre(String code, String label) {
        this.code = code;
        this.label = label;
    }

    public String getCode() {
        return code;
    }

    public String getLabel() {
        return label;
    }
}
