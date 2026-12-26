package sim;
import java.time.*;
public final class Clock {
    public static long millis() { return Sim.now; }
    public static Instant nowInstant() { return Instant.ofEpochMilli(Sim.now); }
    public static LocalDateTime nowLocalDateTime() { return LocalDateTime.ofInstant(nowInstant(), ZoneId.systemDefault()); }
    public static LocalDate nowLocalDate() { return nowLocalDateTime().toLocalDate(); }
    public static LocalTime nowLocalTime() { return nowLocalDateTime().toLocalTime(); }
}
