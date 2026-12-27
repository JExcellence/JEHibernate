package com.example.queries;

import de.jexcellence.jehibernate.entity.base.LongIdEntity;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;

import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "orders")
public class Order extends LongIdEntity {

    public enum Status { PENDING, COMPLETED }

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    private Customer customer;

    @Enumerated(EnumType.STRING)
    private Status status;

    private long totalCents;

    @OneToMany(mappedBy = "order", cascade = CascadeType.ALL)
    private List<OrderItem> items = new ArrayList<>();

    protected Order() {
    }

    public Order(Customer customer, Status status, long totalCents) {
        this.customer = customer;
        this.status = status;
        this.totalCents = totalCents;
    }

    public Order withItem(Product product, int quantity) {
        items.add(new OrderItem(this, product, quantity));
        return this;
    }

    public Customer getCustomer() {
        return customer;
    }

    public Status getStatus() {
        return status;
    }

    public long getTotalCents() {
        return totalCents;
    }

    public List<OrderItem> getItems() {
        return items;
    }
}
