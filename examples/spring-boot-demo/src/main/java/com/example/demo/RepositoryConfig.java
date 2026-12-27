package com.example.demo;

import de.jexcellence.jehibernate.repository.manager.RepositoryRegistry;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The starter provides the registry. Declare a bean for each repository you want to inject. */
@Configuration
class RepositoryConfig {

    @Bean
    UserRepository userRepository(RepositoryRegistry repositories) {
        return repositories.get(UserRepository.class);
    }
}
