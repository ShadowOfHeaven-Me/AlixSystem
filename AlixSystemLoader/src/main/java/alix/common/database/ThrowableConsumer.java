package alix.common.database;

@FunctionalInterface
public interface ThrowableConsumer<T, E extends Throwable> {

    void accept(T obj) throws E;

}