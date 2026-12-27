package com.example.plugin;

import de.jexcellence.jehibernate.entity.base.UuidEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import java.util.UUID;

@Entity
@Table(name = "player_accounts")
public class PlayerAccount extends UuidEntity {

    @Column(nullable = false)
    private String username;
    private long balance;

    protected PlayerAccount() {
    }

    public PlayerAccount(UUID playerId, String username, long balance) {
        setId(playerId);
        this.username = username;
        this.balance = balance;
    }

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public long getBalance() {
        return balance;
    }

    public void setBalance(long balance) {
        this.balance = balance;
    }
}
