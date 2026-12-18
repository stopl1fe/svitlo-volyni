package ua.volyn.svitlo;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class RefreshJob extends JobService {
    static final int JOB_ID = 2101;
    static final int RETRY_ID = 2102;
    static final int REFRESH_INTERVAL_MINUTES = 15;
    private static final long INTERVAL = REFRESH_INTERVAL_MINUTES * 60_000L;
    private static final long FLEX_MILLIS = 5 * 60_000L;
    private static final ExecutorService NETWORK = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private int generation;
    private final Map<Integer, JobParameters> running = new HashMap<>();

    interface Finished {
        void done(boolean success);
    }

    static void install(Context context) {
        JobScheduler jobs = context.getSystemService(JobScheduler.class);
        if (!new Store(context).hasSelection()) {
            jobs.cancel(JOB_ID);
            jobs.cancel(RETRY_ID);
            return;
        }
        JobInfo pending = jobs.getPendingJob(JOB_ID);
        if (pending != null && pending.isPeriodic() && pending.getIntervalMillis() == INTERVAL
                && pending.getFlexMillis() == FLEX_MILLIS && pending.isPersisted()
                && pending.getNetworkType() == JobInfo.NETWORK_TYPE_ANY) return;
        JobInfo job = networkJob(context, JOB_ID).setPeriodic(INTERVAL, FLEX_MILLIS).build();
        if (jobs.schedule(job) != JobScheduler.RESULT_SUCCESS) {
            Log.w("VolynSvitlo", "Background schedule could not be registered");
        }
    }

    private static JobInfo.Builder networkJob(Context context, int id) {
        return new JobInfo.Builder(id, new ComponentName(context, RefreshJob.class))
                .setPersisted(true).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY);
    }

    static boolean connected(Context context) {
        ConnectivityManager manager = context.getSystemService(ConnectivityManager.class);
        Network active = manager.getActiveNetwork();
        NetworkCapabilities caps = active == null ? null : manager.getNetworkCapabilities(active);
        return caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
    }

    // A single catch-up job, shared by manual and scheduled checks. Never loop on a bad response.
    static void updateRetry(Context app, boolean success, boolean retryAttempt) {
        JobScheduler jobs = app.getSystemService(JobScheduler.class);
        if (success || !new Store(app).hasSelection()) {
            if (!retryAttempt && jobs.getPendingJob(RETRY_ID) != null) jobs.cancel(RETRY_ID);
            return;
        }
        if (retryAttempt || jobs.getPendingJob(RETRY_ID) != null) return;
        JobInfo.Builder job = networkJob(app, RETRY_ID);
        if (connected(app)) job.setMinimumLatency(60_000L);
        if (jobs.schedule(job.build()) != JobScheduler.RESULT_SUCCESS) {
            Log.w("VolynSvitlo", "Could not schedule a retry");
        }
    }

    static void refresh(Context context, Finished finished) {
        Context app = context.getApplicationContext();
        refresh(app, false, success -> {
            updateRetry(app, success, false);
            finished.done(success);
        });
    }

    private static void refresh(Context context, boolean background, Finished finished) {
        Context app = context.getApplicationContext();
        NETWORK.execute(() -> {
            Store store = new Store(app);
            List<SavedAddress> addresses = new java.util.ArrayList<>(store.addresses());
            addresses.removeIf(SavedAddress::manual);
            // Avoid duplicate requests from rapid taps, app resume and a concurrent periodic check.
            long now = System.currentTimeMillis();
            addresses.removeIf(a -> !store.incidentFailure(a.id()) && recent(store.incidents(a.id()).checkedAt, now));
            boolean checkSchedule = !store.groups(false).isEmpty();
            Schedule previous = store.read();
            boolean skip = store.lastFailure() == 0 && recent(previous.checkedAt, now)
                    && previous.checkedDate.equals(Schedule.dateAt(now));
            boolean scheduleOk = !checkSchedule || skip || refreshSchedule(app, store, background);
            int checked = refreshIncidents(app, store, addresses);
            MAIN.post(() -> {
                boolean addressesOk = checked == addresses.size();
                if (!addresses.isEmpty()) OutageWidget.update(app);
                DeliveryStatus.checked(app, store, background, scheduleOk, addressesOk);
                finished.done(scheduleOk && addressesOk);
            });
        });
    }

    private static boolean recent(long checkedAt, long now) {
        return checkedAt > 0 && checkedAt <= now && now - checkedAt < 30_000L;
    }

    private static boolean refreshSchedule(Context app, Store store, boolean background) {
        Schedule current;
        try {
            current = VolynSource.fetch(app, store.read());
        } catch (Exception error) {
            MAIN.post(() -> {
                store.failed(System.currentTimeMillis());
                OutageWidget.update(app);
            });
            Log.w("VolynSvitlo", "Could not refresh the schedule", error);
            return false;
        }
        MAIN.post(() -> {
            long now = System.currentTimeMillis();
            Schedule previous = store.read();
            AppHistory.recordChanges(app, previous, current, now);
            for (int group : store.groups(true)) {
                Alerts.notifyChanges(app, previous, current, group, now);
            }
            store.save(current);
            if (background) store.recordBackgroundRefresh(current.checkedAt);
            Alerts.arm(app);
            OutageWidget.update(app);
        });
        return true;
    }

    private static int refreshIncidents(Context app, Store store, List<SavedAddress> addresses) {
        Map<String, java.util.List<SavedAddress>> streets = new HashMap<>();
        int checked = 0;
        for (SavedAddress entry : addresses) {
            OutageAddress address = entry.address;
            String street = AddressDirectory.placeKey(address.city) + "\n" + AddressDirectory.placeKey(address.street);
            streets.computeIfAbsent(street, k -> new java.util.ArrayList<>()).add(entry);
        }
        for (List<SavedAddress> street : streets.values()) {
            String page = fetchStreet(street.get(0).address);
            for (SavedAddress entry : street) {
                Incident.Snapshot result = parseIncidents(page, entry.address);
                if (result != null) checked++;
                MAIN.post(() -> {
                    SavedAddress saved = store.address(entry.id());
                    if (saved == null) return;
                    if (result == null) {
                        store.markIncidentFailure(saved.id());
                    } else {
                        store.saveIncidents(saved.id(), result);
                        Alerts.notifyIncidents(app, saved, result, System.currentTimeMillis());
                    }
                });
            }
        }
        return checked;
    }

    private static String fetchStreet(OutageAddress address) {
        try {
            return IncidentSource.fetchStreet(address);
        } catch (Exception error) {
            Log.w("VolynSvitlo", "Could not get address outages (" + error.getClass().getSimpleName() + ")");
            return null;
        }
    }

    private static Incident.Snapshot parseIncidents(String page, OutageAddress address) {
        if (page == null) return null;
        try {
            return IncidentSource.parse(page, address, System.currentTimeMillis());
        } catch (Exception error) {
            Log.w("VolynSvitlo", "Could not read address outages (" + error.getClass().getSimpleName() + ")");
            return null;
        }
    }

    @Override
    public boolean onStartJob(JobParameters params) {
        if (!new Store(this).hasSelection()) return false;
        // Android can release both jobs at once when connectivity returns.
        running.put(params.getJobId(), params);
        if (running.size() > 1) return true;
        int batch = ++generation;
        DeliveryStatus.started(new Store(this));
        refresh(this, true, success -> {
            if (generation != batch || running.isEmpty()) return;
            boolean retryAttempt = running.containsKey(RETRY_ID);
            JobParameters[] finished = running.values().toArray(new JobParameters[0]);
            running.clear();
            for (JobParameters job : finished) jobFinished(job, false);
            updateRetry(this, success, retryAttempt);
        });
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        running.remove(params.getJobId(), params);
        return true;
    }
}
