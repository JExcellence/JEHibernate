package com.example.queries;

import de.jexcellence.jehibernate.entity.base.LongIdEntity;
import jakarta.persistence.Entity;

@Entity
public class Product extends LongIdEntity {

    private String name;
    private int stock;

    protected Product() {
    }

    public Product(String name, int stock) {
        this.name = name;
        this.stock = stock;
    }

    public String getName() {
        return name;
    }

    public int getStock() {
        return stock;
    }

    public void takeFromStock(int quantity) {
        stock -= quantity;
    }
}
