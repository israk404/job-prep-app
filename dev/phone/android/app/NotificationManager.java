package android.app;
public class NotificationManager { public void notify(int id, Notification n) { sim.Sim.notices.put(id, n.toString()); } public void cancel(int id) { sim.Sim.notices.remove(id); } public void createNotificationChannel(NotificationChannel c) { } public boolean areNotificationsEnabled() { return true; } }
