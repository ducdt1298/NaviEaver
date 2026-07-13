/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2025 DBeaver Corp and others
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.jkiss.dbeaver.registry.task;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.dbeaver.Log;
import org.jkiss.dbeaver.model.app.DBPProject;
import org.jkiss.dbeaver.model.runtime.DBRProgressMonitor;
import org.jkiss.dbeaver.model.runtime.PeriodicJob;
import org.jkiss.dbeaver.model.task.DBTScheduler;
import org.jkiss.dbeaver.model.task.DBTSchedulerExternalSettings;
import org.jkiss.dbeaver.model.task.DBTTask;
import org.jkiss.dbeaver.model.task.DBTTaskExecutionListener;
import org.jkiss.dbeaver.model.task.DBTTaskManager;
import org.jkiss.dbeaver.model.task.DBTTaskRun;
import org.jkiss.dbeaver.model.task.DBTTaskScheduleConfiguration;
import org.jkiss.dbeaver.model.task.DBTTaskScheduleInfo;
import org.jkiss.dbeaver.runtime.DBWorkbench;
import org.jkiss.utils.CommonUtils;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * NaviEaver in-app scheduler.
 * <p>
 * Runs scheduled backup (and any other) tasks from inside the running application on a periodic tick.
 * Unlike an OS-level scheduler it only fires while NaviEaver is running (possibly minimized to the
 * system tray) — that is intentional: the app keeps the already-opened session/credentials so backups
 * run without any separate password storage or headless launcher.
 * <p>
 * The schedule for each task is persisted inside that task's own {@link DBTTask#getProperties() properties}
 * (under {@link #SCHEDULE_PROPERTY}), so it travels with the task and survives restarts. Windows-only for
 * now (registered {@code win32}-gated); see CLAUDE.md for the macOS/Linux TODO.
 */
public class NaviEaverInAppScheduler implements DBTScheduler {

    private static final Log log = Log.getLog(NaviEaverInAppScheduler.class);

    public static final String SCHEDULE_PROPERTY = "navieaver.schedule";

    private static final Duration TICK_PERIOD = Duration.ofMinutes(1);

    // Cache of computed next-run epoch millis, keyed by full task key (projectId/taskId).
    private final Map<String, Long> nextRunByTask = new ConcurrentHashMap<>();
    // Last known human-readable status per task key.
    private final Map<String, String> statusByTask = new ConcurrentHashMap<>();
    // Tasks currently being run by the dispatcher, to avoid overlapping runs.
    private final Set<String> runningTasks = ConcurrentHashMap.newKeySet();

    private volatile boolean dispatcherStarted;

    public NaviEaverInAppScheduler() {
        // The descriptor instantiates this lazily on first access (Tasks view, Auto Backup dialog, or the
        // explicit workbench-startup kick). Starting the dispatcher here guarantees existing schedules
        // resume firing after a restart as soon as the scheduler is touched.
        startDispatcher();
    }

    /**
     * Starts the periodic dispatcher. Idempotent — safe to call from both the workbench startup and
     * lazy instantiation by the Tasks view.
     */
    public synchronized void startDispatcher() {
        if (dispatcherStarted) {
            return;
        }
        dispatcherStarted = true;
        log.debug("Starting NaviEaver in-app backup scheduler dispatcher (tick " + TICK_PERIOD.toMinutes() + "m)");
        new DispatcherJob().scheduleMonitor();
    }

    @NotNull
    @Override
    public String getSchedulerName() {
        return "NaviEaver background scheduler";
    }

    @Override
    public boolean supportsFeature(String feature) {
        return switch (feature) {
            case FEATURE_FREQUENCY_MINUTELY,
                 FEATURE_FREQUENCY_HOURLY,
                 FEATURE_FREQUENCY_HOURLY_EXECUTION_MINUTE,
                 FEATURE_FREQUENCY_DAILY,
                 FEATURE_FREQUENCY_DAILY_START_DATE,
                 FEATURE_FREQUENCY_WEEKLY,
                 FEATURE_FREQUENCY_WEEKLY_START_DATE -> true;
            default -> false;
        };
    }

    @Override
    public RecurrenceType getRecurrenceType() {
        return RecurrenceType.Interval;
    }

    @NotNull
    @Override
    public List<DBTTaskScheduleInfo> getAllScheduledTasks() {
        List<DBTTaskScheduleInfo> result = new ArrayList<>();
        for (DBPProject project : getProjects()) {
            DBTTaskManager taskManager = project.getTaskManager();
            if (taskManager == null) {
                continue;
            }
            for (DBTTask task : taskManager.getAllTasks()) {
                if (hasSchedule(task)) {
                    result.add(makeInfo(task));
                }
            }
        }
        return result;
    }

    @Nullable
    @Override
    public DBTTaskScheduleInfo getScheduledTaskInfo(@NotNull DBTTask task) {
        if (!hasSchedule(task)) {
            return null;
        }
        return makeInfo(task);
    }

    @Nullable
    @Override
    public DBTTaskScheduleConfiguration getScheduledTaskConfiguration(@NotNull DBTTask task) {
        return loadSchedule(task);
    }

    @Override
    public boolean setTaskSchedule(@NotNull DBTTask task, @NotNull DBTTaskScheduleConfiguration scheduleConfiguration) throws DBException {
        task.getProperties().put(SCHEDULE_PROPERTY, serialize(scheduleConfiguration));
        task.getProject().getTaskManager().updateTaskConfiguration(task);
        // Force a fresh next-run computation on the next tick.
        nextRunByTask.remove(taskKey(task));
        startDispatcher();
        return true;
    }

    @Override
    public void removeTaskSchedule(@NotNull DBTTask task, DBTTaskScheduleInfo scheduleInfo) throws DBException {
        task.getProperties().remove(SCHEDULE_PROPERTY);
        task.getProject().getTaskManager().updateTaskConfiguration(task);
        String key = taskKey(task);
        nextRunByTask.remove(key);
        statusByTask.remove(key);
    }

    @Override
    public void refreshScheduledTasks(@NotNull DBRProgressMonitor monitor) {
        // Schedules live in the task properties, which are always in memory — nothing external to refresh.
        // Ensure next-run values exist so the "Next Run" column has something to show.
        for (DBPProject project : getProjects()) {
            DBTTaskManager taskManager = project.getTaskManager();
            if (taskManager == null) {
                continue;
            }
            for (DBTTask task : taskManager.getAllTasks()) {
                DBTTaskScheduleConfiguration cfg = loadSchedule(task);
                if (cfg != null) {
                    nextRunByTask.computeIfAbsent(taskKey(task), k -> initialNextRun(cfg, task));
                }
            }
        }
    }

    @Nullable
    @Override
    public DBTSchedulerExternalSettings openSchedulerSettings() {
        // No external settings UI — scheduling is configured through the Auto Backup dialog.
        return null;
    }

    ///////////////////////////////////////////////////////////////////////
    // Dispatcher

    private class DispatcherJob extends PeriodicJob {
        DispatcherJob() {
            super("NaviEaver backup scheduler", DBWorkbench.getPlatform(), TICK_PERIOD);
        }

        @Override
        protected void doJob(@NotNull DBRProgressMonitor monitor) {
            try {
                long now = System.currentTimeMillis();
                for (DBPProject project : getProjects()) {
                    DBTTaskManager taskManager = project.getTaskManager();
                    if (taskManager == null) {
                        continue;
                    }
                    for (DBTTask task : taskManager.getAllTasks()) {
                        DBTTaskScheduleConfiguration cfg = loadSchedule(task);
                        if (cfg == null) {
                            continue;
                        }
                        String key = taskKey(task);
                        long nextRun = nextRunByTask.computeIfAbsent(key, k -> initialNextRun(cfg, task));
                        if (now >= nextRun && runningTasks.add(key)) {
                            try {
                                runTask(monitor, taskManager, task);
                            } finally {
                                runningTasks.remove(key);
                                // Schedule the following run relative to completion time.
                                nextRunByTask.put(key, computeNextRun(cfg, System.currentTimeMillis()));
                            }
                        }
                    }
                }
            } catch (Throwable e) {
                // Never let the dispatcher die — a single bad task must not stop future backups.
                log.error("Error in backup scheduler dispatch", e);
            }
        }
    }

    private void runTask(@NotNull DBRProgressMonitor monitor, @NotNull DBTTaskManager taskManager, @NotNull DBTTask task) {
        String key = taskKey(task);
        log.debug("Running scheduled task '" + task.getName() + "'");
        try {
            taskManager.runTask(monitor, task, new SchedulerListener(task));
            statusByTask.put(key, "OK");
        } catch (Throwable e) {
            statusByTask.put(key, "Error: " + e.getMessage());
            log.error("Scheduled task '" + task.getName() + "' failed", e);
            notifyUser("Auto backup failed", "Scheduled backup '" + task.getName() + "' failed: " + e.getMessage(), true);
        }
    }

    private static class SchedulerListener implements DBTTaskExecutionListener {
        private final DBTTask task;

        SchedulerListener(DBTTask task) {
            this.task = task;
        }

        @Override
        public void taskStarted(DBTTask task) {
        }

        @Override
        public void taskFinished(DBTTask task, Object result, Throwable error, Object settings) {
            if (error != null) {
                log.error("Scheduled task '" + this.task.getName() + "' finished with error", error);
            } else {
                log.debug("Scheduled task '" + this.task.getName() + "' finished successfully");
                notifyUser("Auto backup completed", "Backup '" + this.task.getName() + "' completed", false);
            }
        }

        @Override
        public void subTaskFinished(DBTTask task, Throwable error, Object settings) {
        }
    }

    ///////////////////////////////////////////////////////////////////////
    // Schedule serialization (kept self-contained within the scheduler)

    private static boolean hasSchedule(@NotNull DBTTask task) {
        return task.getProperties().get(SCHEDULE_PROPERTY) instanceof Map;
    }

    @NotNull
    private static Map<String, Object> serialize(@NotNull DBTTaskScheduleConfiguration cfg) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("frequency", cfg.frequency == null ? DBTTaskScheduleConfiguration.Frequency.MINUTELY.name() : cfg.frequency.name());
        map.put("repetitionInterval", cfg.repetitionInterval);
        map.put("executionMinute", cfg.executionMinute);
        if (cfg.startTime != null) {
            map.put("startTime", cfg.startTime.getTime());
        }
        if (!CommonUtils.isEmpty(cfg.days)) {
            List<Integer> days = new ArrayList<>();
            for (Short d : cfg.days) {
                days.add((int) (short) d);
            }
            map.put("days", days);
        }
        if (cfg.taskName != null) {
            map.put("taskName", cfg.taskName);
        }
        if (cfg.taskDescription != null) {
            map.put("taskDescription", cfg.taskDescription);
        }
        return map;
    }

    @Nullable
    @SuppressWarnings("unchecked")
    private static DBTTaskScheduleConfiguration loadSchedule(@NotNull DBTTask task) {
        Object raw = task.getProperties().get(SCHEDULE_PROPERTY);
        if (!(raw instanceof Map)) {
            return null;
        }
        Map<String, Object> map = (Map<String, Object>) raw;
        DBTTaskScheduleConfiguration cfg = new DBTTaskScheduleConfiguration();
        try {
            cfg.frequency = DBTTaskScheduleConfiguration.Frequency.valueOf(
                CommonUtils.toString(map.get("frequency"), DBTTaskScheduleConfiguration.Frequency.MINUTELY.name()));
        } catch (IllegalArgumentException e) {
            cfg.frequency = DBTTaskScheduleConfiguration.Frequency.MINUTELY;
        }
        cfg.repetitionInterval = CommonUtils.toInt(map.get("repetitionInterval"), 60);
        cfg.executionMinute = CommonUtils.toInt(map.get("executionMinute"), 0);
        Object startTime = map.get("startTime");
        if (startTime != null) {
            cfg.startTime = new Date(CommonUtils.toLong(startTime));
        }
        Object daysObj = map.get("days");
        if (daysObj instanceof List<?> list && !list.isEmpty()) {
            List<Short> days = new ArrayList<>();
            for (Object d : list) {
                days.add((short) CommonUtils.toInt(d));
            }
            cfg.days = days;
        }
        cfg.taskName = CommonUtils.toString(map.get("taskName"), null);
        cfg.taskDescription = CommonUtils.toString(map.get("taskDescription"), null);
        return cfg;
    }

    ///////////////////////////////////////////////////////////////////////
    // Next-run computation

    private long initialNextRun(@NotNull DBTTaskScheduleConfiguration cfg, @NotNull DBTTask task) {
        long now = System.currentTimeMillis();
        DBTTaskRun lastRun = task.getLastRun();
        long base = lastRun != null ? lastRun.getStartTime().getTime()
            : (cfg.startTime != null ? cfg.startTime.getTime() : now);
        long next = computeNextRun(cfg, base);
        if (next <= now) {
            if (cfg.frequency == DBTTaskScheduleConfiguration.Frequency.MINUTELY) {
                // A missed interval backup — fire it promptly on the next tick to catch up.
                return now;
            }
            // Fixed-time schedule: advance to the next future occurrence (do not replay missed slots).
            int guard = 0;
            while (next <= now && guard++ < 1000) {
                next = computeNextRun(cfg, next);
            }
        }
        return next;
    }

    private long computeNextRun(@NotNull DBTTaskScheduleConfiguration cfg, long from) {
        DBTTaskScheduleConfiguration.Frequency freq = cfg.frequency == null
            ? DBTTaskScheduleConfiguration.Frequency.MINUTELY : cfg.frequency;
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(from);
        cal.set(Calendar.MILLISECOND, 0);

        switch (freq) {
            case MINUTELY -> {
                int interval = Math.max(1, cfg.repetitionInterval);
                cal.add(Calendar.MINUTE, interval);
            }
            case HOURLY -> {
                int minute = clampMinute(cfg.executionMinute);
                cal.set(Calendar.SECOND, 0);
                cal.set(Calendar.MINUTE, minute);
                if (cal.getTimeInMillis() <= from) {
                    cal.add(Calendar.HOUR_OF_DAY, 1);
                }
            }
            case DAILY -> {
                applyTimeOfDay(cal, cfg);
                if (cal.getTimeInMillis() <= from) {
                    cal.add(Calendar.DAY_OF_MONTH, 1);
                }
            }
            case WEEKLY -> {
                applyTimeOfDay(cal, cfg);
                Set<Integer> days = weekdays(cfg);
                // Advance day-by-day until we hit an allowed weekday strictly in the future.
                int guard = 0;
                while ((cal.getTimeInMillis() <= from || !days.contains(cal.get(Calendar.DAY_OF_WEEK))) && guard++ < 14) {
                    cal.add(Calendar.DAY_OF_MONTH, 1);
                    applyTimeOfDay(cal, cfg);
                }
            }
            default -> cal.add(Calendar.DAY_OF_MONTH, 1);
        }
        return cal.getTimeInMillis();
    }

    private static void applyTimeOfDay(@NotNull Calendar cal, @NotNull DBTTaskScheduleConfiguration cfg) {
        cal.set(Calendar.SECOND, 0);
        if (cfg.startTime != null) {
            Calendar start = Calendar.getInstance();
            start.setTime(cfg.startTime);
            cal.set(Calendar.HOUR_OF_DAY, start.get(Calendar.HOUR_OF_DAY));
            cal.set(Calendar.MINUTE, start.get(Calendar.MINUTE));
        } else {
            cal.set(Calendar.HOUR_OF_DAY, 0);
            cal.set(Calendar.MINUTE, clampMinute(cfg.executionMinute));
        }
    }

    @NotNull
    private static Set<Integer> weekdays(@NotNull DBTTaskScheduleConfiguration cfg) {
        Set<Integer> days = ConcurrentHashMap.newKeySet();
        if (!CommonUtils.isEmpty(cfg.days)) {
            for (Short d : cfg.days) {
                days.add((int) (short) d);
            }
        }
        if (days.isEmpty()) {
            // No day selected — treat as every day.
            for (int d = Calendar.SUNDAY; d <= Calendar.SATURDAY; d++) {
                days.add(d);
            }
        }
        return days;
    }

    private static int clampMinute(int minute) {
        if (minute < 0) {
            return 0;
        }
        return Math.min(minute, 59);
    }

    ///////////////////////////////////////////////////////////////////////
    // Helpers

    @NotNull
    private DBTTaskScheduleInfo makeInfo(@NotNull DBTTask task) {
        String key = taskKey(task);
        Long nextRun = nextRunByTask.get(key);
        DBTTaskScheduleConfiguration cfg = loadSchedule(task);
        if (nextRun == null && cfg != null) {
            nextRun = initialNextRun(cfg, task);
            nextRunByTask.put(key, nextRun);
        }
        String nextRunInfo = nextRun == null ? null
            : new Date(nextRun).toString();
        return new ScheduleInfoImpl(task.getProject().getId(), task.getId(), nextRunInfo, statusByTask.get(key));
    }

    @NotNull
    private static String taskKey(@NotNull DBTTask task) {
        return task.getProject().getId() + "/" + task.getId();
    }

    @NotNull
    private static List<? extends DBPProject> getProjects() {
        return DBWorkbench.getPlatform().getWorkspace().getProjects();
    }

    private static void notifyUser(@NotNull String title, @NotNull String message, boolean error) {
        try {
            DBWorkbench.getPlatformUI().showNotification(title, message, error, null);
        } catch (Throwable e) {
            log.debug("Error delivering scheduler notification", e);
        }
    }

    private record ScheduleInfoImpl(
        String projectId,
        String taskId,
        String nextRunInfo,
        String status
    ) implements DBTTaskScheduleInfo {
        @Nullable
        @Override
        public String getProjectId() {
            return projectId;
        }

        @NotNull
        @Override
        public String getTaskId() {
            return taskId;
        }

        @Nullable
        @Override
        public String getNextRunInfo() {
            return nextRunInfo;
        }

        @Nullable
        @Override
        public String getStatus() {
            return status;
        }
    }
}
