package de.jexcellence.library;

import de.jexcellence.jehibernate.entity.base.LongIdEntity;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.OneToMany;

import java.util.ArrayList;
import java.util.List;

@Entity
public class Author extends LongIdEntity {

    private String name;
    private String country;
    private int rating;

    @OneToMany(mappedBy = "author", cascade = CascadeType.ALL, fetch = FetchType.LAZY)
    private List<Book> books = new ArrayList<>();

    protected Author() {
    }

    public Author(String name, String country, int rating) {
        this.name = name;
        this.country = country;
        this.rating = rating;
    }

    public Author withBooks(String... titles) {
        for (String title : titles) {
            books.add(new Book(title, this));
        }
        return this;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getCountry() {
        return country;
    }

    public int getRating() {
        return rating;
    }

    public List<Book> getBooks() {
        return books;
    }
}
