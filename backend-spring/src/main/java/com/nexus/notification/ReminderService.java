package com.nexus.notification;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Pending-application reminders (the Node cron's intent, without its every-minute,
 * every-application emails).
 *
 * <p>An application is due when it is {@code pending} (not blocked, approved or rejected),
 * nothing has happened to it for {@code min-idle}, and it was not reminded about within
 * {@code interval}. Due applications are <em>claimed</em> in one short transaction that sets
 * {@code last_reminder_at} using {@code FOR UPDATE SKIP LOCKED}: overlapping runs, or
 * several application instances, never claim the same row, so no student gets duplicates.
 * Emails are sent after that transaction commits; if sending fails, the claim is undone so
 * the next run tries again.
 */
@Slf4j
@Service
public class ReminderService {

    private static final String CLAIM = """
            with due as (
                select a.id, a.last_reminder_at as previous
                from applications a
                where a.status = 'pending'
                  and coalesce((select max(t.occurred_at) from application_timeline t
                                where t.application_id = a.id), a.created_at) <= ?
                  and (a.last_reminder_at is null or a.last_reminder_at <= ?)
                order by a.created_at, a.id
                limit ?
                for update of a skip locked)
            update applications a
               set last_reminder_at = ?
              from due, users u
             where a.id = due.id and u.id = a.student_id
            returning a.id::text, u.name, u.email, a.current_stage, due.previous""";

    private final JdbcTemplate jdbc;
    private final MailNotifier notifier;
    private final NotificationProperties properties;
    private final Clock clock;
    private final TransactionTemplate tx;

    public ReminderService(JdbcTemplate jdbc, MailNotifier notifier, NotificationProperties properties, Clock clock,
                           PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.notifier = notifier;
        this.properties = properties;
        this.clock = clock;
        this.tx = new TransactionTemplate(transactionManager);
    }

    record Claimed(String applicationId, String name, String email, String stage, Timestamp previous) {
    }

    /** One reminder run. Returns the number of reminders sent. */
    public int sendDueReminders() {
        if (!notifier.isEnabled()) {
            log.debug("Email disabled; skipping reminders");
            return 0;
        }
        NotificationProperties.Reminders settings = properties.reminders();
        // Microseconds: what timestamptz stores, so the undo below matches the stored value exactly.
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        Timestamp claimedAt = Timestamp.from(now);
        List<Claimed> claimed = tx.execute(status -> jdbc.query(CLAIM,
                (rs, i) -> new Claimed(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getTimestamp(5)),
                Timestamp.from(now.minus(settings.minIdle())), Timestamp.from(now.minus(settings.interval())),
                settings.batchSize(), claimedAt));
        if (claimed == null || claimed.isEmpty()) {
            return 0;
        }
        int sent = 0;
        for (Claimed c : claimed) {
            if (notifier.send(new NotificationEvent.PendingReminder(c.applicationId(), c.name(), c.email(),
                    c.stage()))) {
                sent++;
            } else {
                // Undo this run's claim (unless something else changed the row since).
                jdbc.update("update applications set last_reminder_at = ? where id = ? and last_reminder_at = ?",
                        c.previous(), c.applicationId(), claimedAt);
            }
        }
        log.info("Reminder run: {} due, {} sent", claimed.size(), sent);
        return sent;
    }
}
