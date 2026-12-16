package io.ddd4j.ai.samples.agent.paw;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Getter;
import org.springframework.util.StringUtils;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

/** 每个任务具有不复用的编号。周期为每天、具体星期几或单次执行日期。 */
@Getter
final class ScheduledTask {
    private final int id;
    private final int revision;
    private final String day;
    private final String time;
    private final String task;
    private final boolean cancelled;

    @JsonCreator
    ScheduledTask(@JsonProperty("id") int id, @JsonProperty("revision") int revision,
                  @JsonProperty("day") String day, @JsonProperty("time") String time,
                  @JsonProperty("task") String task, @JsonProperty(value = "cancelled", required = true) boolean cancelled) {
        if (id <= 0 || revision <= 0 || !StringUtils.hasText(day) || !StringUtils.hasText(time)
                || !time.matches("(?:[01][0-9]|2[0-3]):[0-5][0-9]") || !StringUtils.hasText(task)
                || task.length() > 500 || task.codePoints().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("请检查任务编号、日期、HH:mm 时间和 1 至 500 字的单行任务内容");
        }
        if (day.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) {
            try {
                LocalDate.parse(day);
            } catch (DateTimeParseException invalid) {
                throw new IllegalArgumentException("请提供有效的执行日期");
            }
        } else if (!"DAILY".equals(day)) {
            DayOfWeek.valueOf(day);
        }
        this.id = id;
        this.revision = revision;
        this.day = day;
        this.time = time;
        this.task = task;
        this.cancelled = cancelled;
    }

    String kind() {
        if ("DAILY".equals(day)) {
            return "daily";
        }
        return day.contains("-") ? "reminder" : "weekly";
    }

    boolean due(LocalDateTime now) {
        return !cancelled && time.equals(now.toLocalTime().truncatedTo(ChronoUnit.MINUTES).toString())
                && ("DAILY".equals(day) || day.equals(now.getDayOfWeek().name()) || day.equals(now.toLocalDate().toString()));
    }

    void validateUpcoming() {
        if ("reminder".equals(kind()) && !LocalDate.parse(day).atTime(LocalTime.parse(time)).isAfter(LocalDateTime.now())) {
            throw new IllegalArgumentException("提醒应安排在未来");
        }
    }

    ScheduledTask revise(String nextDay, String nextTime, String description, boolean cancel) {
        return new ScheduledTask(id, revision + 1, Objects.requireNonNullElse(nextDay, day),
                Objects.requireNonNullElse(nextTime, time), Objects.requireNonNullElse(description, task), cancel);
    }

    String summary() {
        return "任务 " + id + " · " + day + " " + time + " " + task;
    }
}
