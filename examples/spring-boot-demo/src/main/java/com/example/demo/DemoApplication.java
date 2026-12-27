package com.example.demo;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class DemoApplication {

    private static final Logger LOGGER = LoggerFactory.getLogger(DemoApplication.class);

    public static void main(String[] args) {
        try (var context = SpringApplication.run(DemoApplication.class, args)) {
            UserService users = context.getBean(UserService.class);
            users.register("alice@example.com", "Alice");
            User bob = users.register("bob@example.com", "Bob");
            users.deactivate(bob.getId());

            LOGGER.info("Active users: {}", users.activeUsers(0, 10).totalElements());
            LOGGER.info("Search for 'example.com': {}", users.search("example.com"));
        }
    }
}
