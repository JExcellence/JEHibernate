package de.jexcellence.jehibernate.repository.base;

import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.lang.reflect.TypeVariable;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Resolves the entity type a repository class binds to {@link Repository}'s first type parameter,
 * however many generic base classes or interfaces lie in between. Internal to JEHibernate.
 *
 * @since 4.3
 */
public final class EntityTypeResolver {

    private EntityTypeResolver() {
    }

    /**
     * @param repositoryClass a repository class
     * @return the entity class, or empty if the hierarchy leaves it unbound (e.g. a raw subclass)
     */
    public static Optional<Class<?>> resolve(Class<?> repositoryClass) {
        return Optional.ofNullable(resolve(repositoryClass, Map.of()));
    }

    private static Class<?> resolve(Type type, Map<TypeVariable<?>, Type> inherited) {
        Class<?> raw = rawClass(type);
        if (raw == null || !Repository.class.isAssignableFrom(raw)) {
            return null;
        }
        Map<TypeVariable<?>, Type> bindings = bind(type, raw, inherited);
        if (raw == Repository.class) {
            return rawClass(bindings.get(Repository.class.getTypeParameters()[0]));
        }
        Class<?> resolved = resolve(raw.getGenericSuperclass(), bindings);
        for (Type parent : raw.getGenericInterfaces()) {
            if (resolved == null) {
                resolved = resolve(parent, bindings);
            }
        }
        return resolved;
    }

    private static Map<TypeVariable<?>, Type> bind(Type type, Class<?> raw, Map<TypeVariable<?>, Type> inherited) {
        if (!(type instanceof ParameterizedType parameterized)) {
            return Map.of();
        }
        Map<TypeVariable<?>, Type> bindings = new HashMap<>();
        TypeVariable<?>[] parameters = raw.getTypeParameters();
        Type[] arguments = parameterized.getActualTypeArguments();
        for (int i = 0; i < parameters.length; i++) {
            bindings.put(parameters[i], inherited.getOrDefault(arguments[i], arguments[i]));
        }
        return bindings;
    }

    private static Class<?> rawClass(Type type) {
        if (type instanceof Class<?> clazz) {
            return clazz;
        }
        return type instanceof ParameterizedType parameterized ? (Class<?>) parameterized.getRawType() : null;
    }
}
