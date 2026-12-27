package com.example.plugin;

import de.jexcellence.jehibernate.entity.base.LongIdEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

@Entity
@Table(name = "warps")
public class Warp extends LongIdEntity {

    @Column(nullable = false, unique = true)
    private String name;
    private String world;
    private double x;
    private double y;
    private double z;

    protected Warp() {
    }

    public Warp(String name) {
        this.name = name;
    }

    public void moveTo(String world, double x, double y, double z) {
        this.world = world;
        this.x = x;
        this.y = y;
        this.z = z;
    }

    public String getName() {
        return name;
    }

    public String getWorld() {
        return world;
    }

    public double getX() {
        return x;
    }

    public double getY() {
        return y;
    }

    public double getZ() {
        return z;
    }
}
