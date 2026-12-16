# Clock: alarms, timers, calendar

## Calendar — works

`CalendarContract` on this device supports:

- Calendars/Events tables via plain `query`/`insert`/`delete`.
- Recurring-event expansion only through the Instances URI with the time range
  embedded in the path (`content://com.android.calendar/instances/when/{start}/{end}`);
  the plain `Instances.CONTENT_URI` + selection form throws "Unknown URL".
- Needs `READ_/WRITE_CALENDAR` runtime permissions (requested at startup).
- Holiday calendars report writable access levels — `pickCalendar` filters
  `%holiday%` account names and prefers the highest access level.

## Alarms/timers — blocked by Onyx power management (without whitelist/root)

Boox firmware (`android.onyx.pm.OnyxAlarmHelper` in framework.jar, called from
AlarmManagerService) silently drops alarm registrations for apps that are not
"full PM access" (system apps) or in `PMBundle`'s `alarmSchemas` whitelist:

```
AlarmManager: ***** Do not allow [com.boox.agent] set action=[...]
```

No exception is thrown; the alarm simply never exists. Checks are
`PMBundle.allowAlarm(pkg, action) || isFullPMAccessPkg(pkg)`; the whitelist lives
in an MMKV-backed `PMConfig` under /data (root-only). `deviceidle` whitelisting,
`RUN_IN_BACKGROUND`/`WAKE_LOCK` appops, and standby exemption do not affect it.
The Boox clock app works because it is a system app with `fullPMAccess=true`.

Status: the alarm/timer tool was removed from the app (2026-10-06) since it cannot
work on this firmware; only calendar actions remain (`CalendarTool`). Notes below
are kept for reference should the restriction ever be lifted.

Approaches tried before removal:

- Scheduling via `AlarmManager.setAlarmClock` with a post-schedule check against
  `AlarmManager.getNextAlarmClock()` (silently-dropped registrations detected
  and reported instead of claimed as success).
- App-pref persistence + `BOOT_COMPLETED` re-arm receiver.

Possible future routes:

- A user-facing Boox power toggle, if one exists in Settings, that flips
  `PMBundle.isWakeup`/schemas.
- Root/whitelist: add `com.boox.agent` to the alarm schema/MMKV config.
- WorkManager/JobScheduler approximation (delayed, not exact) while device awake.
- Foreground-service in-process timer while the app is alive.
