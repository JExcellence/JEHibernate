package com.example.cache;

import de.jexcellence.jehibernate.entity.base.LongIdEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;

@Entity
public class Article extends LongIdEntity {

    @Column(nullable = false, unique = true)
    private String slug;
    private String title;

    protected Article() {
    }

    public Article(String slug, String title) {
        this.slug = slug;
        this.title = title;
    }

    public String getSlug() {
        return slug;
    }

    public void setSlug(String slug) {
        this.slug = slug;
    }

    public String getTitle() {
        return title;
    }
}
