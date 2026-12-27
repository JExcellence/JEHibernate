package com.example.demo;

import de.jexcellence.jehibernate.repository.query.PageResult;
import de.jexcellence.jehibernate.repository.query.Specifications;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class UserService {

    private static final String DISPLAY_NAME = "displayName";

    /** What a user list shows. */
    public record UserSummary(Long id, String displayName) {
    }

    private final UserRepository users;

    UserService(UserRepository users) {
        this.users = users;
    }

    /** The unique constraint on the email column rejects duplicates, also under concurrent requests. */
    public User register(String email, String displayName) {
        return users.create(new User(email, displayName));
    }

    public void deactivate(Long userId) {
        users.withSessionVoid(session -> session.find(User.class, userId).orElseThrow().deactivate());
    }

    public PageResult<User> activeUsers(int page, int size) {
        return users.query().and("active", true).orderBy(DISPLAY_NAME).getPage(page, size);
    }

    public List<UserSummary> search(String text) {
        String pattern = "%" + text + "%";
        return users.query()
            .where(Specifications.<User>like("email", pattern).or(Specifications.like(DISPLAY_NAME, pattern)))
            .orderBy(DISPLAY_NAME)
            .listAs(UserSummary.class, "id", DISPLAY_NAME);
    }
}
