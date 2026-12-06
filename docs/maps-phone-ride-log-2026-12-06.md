# ARM release phone ride log, 6 December 2026

The rider pasted this diagnostic after reporting that the main arrow failed on
the installed r5 ARM release. The final line is incomplete in the supplied text.

Android completed two straight-arrow display writes, at 21:40:36 and 21:42:11.
The log then records source loss and invalid distance, respectively, before
display withdrawal and later Bluetooth failure. The write callbacks establish
Android completion. The physical rendering and cause of the Maps withdrawals
remain open. See the [integration handoff](maps-full-integration.md).

```text
2026-12-06 21:17:45 · Maps · waiting for fresh guidance · phone approval required
2026-12-06 21:17:58 · Maps · waiting for fresh guidance · source lost
2026-12-06 21:17:59 · Maps · waiting for fresh guidance · invalid distance
2026-12-06 21:18:00 · Maps · waiting for fresh guidance · source lost
2026-12-06 21:18:03 · Maps · waiting for fresh guidance · rerouting
2026-12-06 21:18:03 · Maps · waiting for fresh guidance · source lost
2026-12-06 21:18:04 · Maps · waiting for fresh guidance · phone approval required
2026-12-06 21:18:34 · Maps · waiting for fresh guidance · invalid distance
2026-12-06 21:18:37 · Maps · waiting for fresh guidance · phone approval required
2026-12-06 21:18:42 · Maps · waiting for fresh guidance · rerouting
2026-12-06 21:18:42 · Maps · waiting for fresh guidance · source lost
2026-12-06 21:18:43 · Maps · waiting for fresh guidance · phone approval required
2026-12-06 21:18:45 · Maps · waiting for fresh guidance · invalid distance
2026-12-06 21:18:48 · Maps · waiting for fresh guidance · rerouting
2026-12-06 21:18:48 · Maps · waiting for fresh guidance · source lost
2026-12-06 21:18:49 · Maps · waiting for fresh guidance · phone approval required
2026-12-06 21:18:53 · Maps · waiting for fresh guidance · invalid distance
2026-12-06 21:19:10 · Maps · waiting for fresh guidance · phone approval required
2026-12-06 21:19:12 · Maps · waiting for fresh guidance · invalid distance
2026-12-06 21:19:22 · Maps · trip ended
2026-12-06 21:37:31 · +0.000 s · Setup and tests · idle · Session started
2026-12-06 21:37:31 · +0.047 s · Setup and tests · scanning · Phase changed
2026-12-06 21:37:33 · +1.982 s · Setup and tests · registering · Phase changed
2026-12-06 21:37:33 · +1.983 s · Setup and tests · registering · Bench setup started with a time limit · 90 s
2026-12-06 21:37:33 · +2.060 s · Setup and tests · connecting · Phase changed
2026-12-06 21:37:34 · +2.488 s · Setup and tests · connecting · Android reported the link connected · Android status 0
2026-12-06 21:37:34 · +2.489 s · Setup and tests · discovering · Phase changed
2026-12-06 21:37:34 · +2.891 s · Setup and tests · requesting pin · Phase changed
2026-12-06 21:37:34 · +3.096 s · Setup and tests · requesting pin · GATT write submitted · Write: setup
2026-12-06 21:37:34 · +3.099 s · Setup and tests · awaiting pin · Phase changed
2026-12-06 21:37:36 · +5.106 s · Setup and tests · awaiting pin · GATT write submitted · Write: keepalive
2026-12-06 21:37:41 · +9.526 s · Setup and tests · submitting pin · Phase changed
2026-12-06 21:37:41 · +9.531 s · Setup and tests · submitting pin · GATT write submitted · Write: setup
2026-12-06 21:37:41 · +9.537 s · Setup and tests · provisional · Phase changed
2026-12-06 21:37:43 · +11.542 s · Setup and tests · provisional · GATT write submitted · Write: keepalive
2026-12-06 21:37:45 · +13.824 s · Setup and tests · ready · Phase changed
2026-12-06 21:37:55 · Compass · waiting for link
2026-12-06 21:38:16 · Maps · waiting for fresh guidance · invalid distance
2026-12-06 21:38:17 · Maps · waiting for fresh guidance · source lost
2026-12-06 21:38:27 · Maps · trip ended
2026-12-06 21:38:34 · Maps · no active trip
2026-12-06 21:39:00 · +88.762 s · Setup and tests · ready · Display sample selected
2026-12-06 21:39:00 · +88.767 s · Setup and tests · ready · GATT write submitted · Write: test display · Appearance: day
2026-12-06 21:39:00 · Android completed test display write · day · straight
2026-12-06 21:39:20 · +108.904 s · Setup and tests · ready · Display sample selected
2026-12-06 21:39:20 · Android completed test display write · day · left
2026-12-06 21:39:29 · +117.900 s · Setup and tests · ready · Sample ended. Display refresh stopped
2026-12-06 21:39:30 · +119.007 s · Setup and tests · ready · GATT write submitted · Write: keepalive
2026-12-06 21:39:33 · +122.265 s · Setup and tests · ready · Android reported the link disconnected · Android status 19 · Last submitted write: keepalive · Last Android-confirmed write: keepalive (1.236 s ago) · Last Android-confirmed display: test display (5.262 s ago)
2026-12-06 21:39:33 · +122.267 s · Setup and tests · ready · Retry scheduled · 1 s
2026-12-06 21:39:33 · +122.283 s · Setup and tests · retry wait · Phase changed
2026-12-06 21:39:34 · +123.310 s · Setup and tests · scanning · Phase changed
2026-12-06 21:39:35 · +123.439 s · Setup and tests · registering · Phase changed
2026-12-06 21:39:35 · +123.442 s · Setup and tests · registering · Bench setup started with a time limit · 90 s
2026-12-06 21:39:35 · +123.474 s · Setup and tests · connecting · Phase changed
2026-12-06 21:39:35 · +123.800 s · Setup and tests · connecting · Android reported the link connected · Android status 0
2026-12-06 21:39:35 · +123.800 s · Setup and tests · discovering · Phase changed
2026-12-06 21:39:35 · +124.188 s · Setup and tests · resuming · Phase changed
2026-12-06 21:39:36 · +124.391 s · Setup and tests · resuming · GATT write submitted · Write: setup
2026-12-06 21:39:36 · +124.392 s · Setup and tests · syncing clock · Phase changed
2026-12-06 21:39:36 · +124.599 s · Setup and tests · first ping · Phase changed
2026-12-06 21:39:36 · +124.803 s · Setup and tests · second ping · Phase changed
2026-12-06 21:39:36 · +125.008 s · Setup and tests · settling · Phase changed
2026-12-06 21:39:36 · +125.308 s · Setup and tests · ready · Phase changed
2026-12-06 21:39:38 · +127.015 s · Setup and tests · ready · GATT write submitted · Write: keepalive
2026-12-06 21:39:39 · +127.812 s · Pod navigation · ready · Changed controls on the same Pod link · Last submitted write: keepalive · Last Android-confirmed write: keepalive (0.787 s ago) · Last Android-confirmed display: none
2026-12-06 21:39:39 · Compass · waiting for course · waiting for fix
2026-12-06 21:39:41 · Compass · waiting for course · low speed
2026-12-06 21:39:44 · Compass · waiting for course · inaccurate bearing
2026-12-06 21:39:46 · Compass · waiting for course · low speed
2026-12-06 21:39:51 · Rider marked a test moment
2026-12-06 21:39:51 · Maps · no active trip
2026-12-06 21:39:51 · Pod appearance preference · day
2026-12-06 21:39:51 · Compass · waiting for course · low speed
2026-12-06 21:40:16 · Compass · waiting for maps · maps status unavailable
2026-12-06 21:40:22 · Maps · waiting for fresh guidance · phone approval required
2026-12-06 21:40:22 · Compass · waiting for maps · maps active
2026-12-06 21:40:34 · Maps · guiding
2026-12-06 21:40:36 · Pod guidance · armed
2026-12-06 21:40:36 · Pod guidance · eligible · straight
2026-12-06 21:40:36 · +185.260 s · Pod navigation · ready · GATT write submitted · Write: Maps display · Appearance: day
2026-12-06 21:40:36 · Android completed Maps display write · day · straight
2026-12-06 21:40:53 · Maps · recovering · source lost
2026-12-06 21:40:53 · Pod guidance · waiting for cue
2026-12-06 21:40:53 · +201.530 s · Pod navigation · ready · Maps display guidance withdrawn · Last submitted write: Maps display · Last Android-confirmed write: Maps display (0.250 s ago) · Last Android-confirmed display: Maps display (0.250 s ago)
2026-12-06 21:40:54 · +203.293 s · Pod navigation · ready · GATT write submitted · Write: keepalive
2026-12-06 21:40:58 · +207.320 s · Pod navigation · ready · Android rejected a GATT write · Android status 4 · Write: keepalive
2026-12-06 21:40:58 · +207.321 s · Pod navigation · ready · Retry scheduled · 1 s
2026-12-06 21:40:58 · +207.344 s · Pod navigation · retry wait · Phase changed
2026-12-06 21:40:58 · Compass · waiting for link
2026-12-06 21:41:00 · +208.362 s · Pod navigation · scanning · Phase changed
2026-12-06 21:41:00 · +208.423 s · Pod navigation · registering · Phase changed
2026-12-06 21:41:00 · +208.436 s · Pod navigation · connecting · Phase changed
2026-12-06 21:41:01 · +209.939 s · Pod navigation · connecting · Android reported the link connected · Android status 0
2026-12-06 21:41:01 · +209.940 s · Pod navigation · discovering · Phase changed
2026-12-06 21:41:01 · +209.950 s · Pod navigation · resuming · Phase changed
2026-12-06 21:41:01 · +210.153 s · Pod navigation · resuming · GATT write submitted · Write: setup
2026-12-06 21:41:01 · +210.155 s · Pod navigation · syncing clock · Phase changed
2026-12-06 21:41:02 · +210.359 s · Pod navigation · first ping · Phase changed
2026-12-06 21:41:02 · +210.564 s · Pod navigation · second ping · Phase changed
2026-12-06 21:41:02 · +210.768 s · Pod navigation · settling · Phase changed
2026-12-06 21:41:02 · +211.069 s · Pod navigation · ready · Phase changed
2026-12-06 21:41:02 · Compass · waiting for maps · maps active
2026-12-06 21:41:03 · Maps · reattach required · source lost
2026-12-06 21:41:03 · Pod guidance · disarmed
2026-12-06 21:41:03 · Compass · waiting for maps · maps status unavailable
2026-12-06 21:41:04 · +212.771 s · Pod navigation · ready · GATT write submitted · Write: keepalive
2026-12-06 21:41:43 · Maps · waiting for fresh guidance · source lost
2026-12-06 21:41:43 · Compass · waiting for maps · maps active
2026-12-06 21:41:48 · Pod guidance · armed
2026-12-06 21:41:48 · Pod guidance · waiting for cue
2026-12-06 21:42:11 · Maps · guiding
2026-12-06 21:42:11 · Pod guidance · eligible · straight
2026-12-06 21:42:11 · +279.606 s · Pod navigation · ready · GATT write submitted · Write: Maps display · Appearance: day
2026-12-06 21:42:11 · Android completed Maps display write · day · straight
2026-12-06 21:42:15 · Maps · waiting for fresh guidance · invalid distance
2026-12-06 21:42:15 · Pod guidance · waiting for cue
2026-12-06 21:42:15 · +283.551 s · Pod navigation · ready · Maps display guidance withdrawn · Last submitted write: Maps display · Last Android-confirmed write: Maps display (1.928 s ago) · Last Android-confirmed display: Maps display (1.928 s ago)
2026-12-06 21:42:15 · +283.629 s · Pod navigation · ready · GATT write submitted · Write: keepalive
2026-12-06 21:42:18 · +286.992 s · Pod navigation · ready · Android reported the link disconnected · Android status 19 · Last submitted write: keepalive · Last Android-confirmed write: keepalive (1.352 s ago) · Last Android-confirmed display: Maps display (5.369 s ago)
2026-12-06 21:42:18 · +286.993 s · Pod navigation · ready · Retry scheduled · 1 s
2026-12-06 21:42:18 · +287.009 s · Pod navigation · retry wait · Phase changed
2026-12-06 21:42:18 · Compass · waiting for link
2026-12-06 21:42:19 · +288.030 s · Pod navigation · scanning · Phase changed
2026-12-06 21:42:19 · +288.173 s · Pod navigation · registering · Phase changed
2026-12-06 21:42:19 · +288.187 s · Pod navigation · connecting · Phase changed
2026-12-06 21:42:20 · +288.552 s · Pod navigation · connecting · Android reported the link connected · Android status 0
2026-12-06 21:42:20 · +288.552 s · Pod navigation · discovering · Phase changed
2026-12-06 21:42:20 · +288.968 s · Pod navigation · resuming · Phase changed
2026-12-06 21:42:20 · +289.171 s · Pod navigation · resuming · GATT write submitted · Write: setup
2026-12-06 21:42:20 · +289.173 s · Pod navigation · syncing clock · Phase changed
2026-12-06 21:42:21 · +289.378 s · Pod navigation · first ping · Phase changed
2026-12-06 21:42:21 · +289.582 s · Pod navigation · second ping · Phase changed
2026-12-06 21:42:21 · +289.785 s · Pod navigation · settling · Phase changed
2026-12-06 21:42:21 · +290.088 s · Pod navigation · ready · Phase changed
2026-12-06 21:42:21 · Compass · waiting for maps · maps active
2026-12-06 21:42:23 · +291.797 s · Pod navigation · ready · GATT write submitted · Write: keepalive
2026-12-06 21:42:24 · Maps · waiting for fresh guidance · phone approval required
2026-12-06 21:42:24 · Pod guidance · maps approval needed
2026-12-06 21:42:28 · Maps · waiting for fresh guidance · invalid distance
2026-12-06 21:42:28 · Pod guidance · waiting for cue
2026-12-06 21:42:30 · Maps · waiting for fresh guidance · phone approval required
2026-12-06 21:42:30 · Pod guidance · maps approval needed
2026-12-06 21:45:33 · +481.890 s · Pod navigation · ready · Android reported the link disconnected · Android status 8 · Last submitted write: keepalive · Last Android-confirmed write: keepalive (1.186 s ago) · Last Android-confirmed display: none
2026-12-06 21:45:33 · +481.892 s · Pod navigation · ready · Retry scheduled · 1 s
2026-12-06 21:45:33 · +481.907 s · Pod navigation · retry wait · Phase changed
2026-12-06 21:45:33 · Compass · waiting for link
2026-12-06 21:45:34 · +482.925 s · Pod navigation · scanning · Phase changed
2026-12-06 21:45:49 · +497.942 s · Pod navigation · scanning · Scan window ended without finding the Pod · 15 s
2026-12-06 21:45:49 · +497.942 s · Pod navigation · scanning · Retry scheduled · 3 s
2026-12-06 21:45:49 · +497.943 s · Pod navigation · retry wait · Phase changed
2026-12-06 21:45:52 · +500.971 s · Pod navigation · scanning · Phase changed
2026-12-06 21:46:02 · Maps · waiting for fresh guidance · rerouting
2026-12-06 21:46:02 · Pod guidance · waiting for cue
2026-12-06 21:46:02 · Maps · waiting for fresh guidance · source lost
2026-12-06 21:46:03 · Maps · guiding
2026-12-06 21:46:03 · Pod guidance · eligible · straight
2026-12-06 21:46:07 · +515.980 s · Pod navigation · scanning · Scan window ended without finding the Pod · 15 s
2026-12-06 21:46:07 · +515.980 s · Pod navigation · scanning · Retry scheduled · 8 s
2026-12-06 21:46:07 · +515.980 s · Pod navigation · retry wait · Phase changed
2026-12-06 21:46:15 · +524.010 s · Pod navigation · scanning · Phase changed
2026-12-06 21:46:30 · +539.030 s · Pod navigation · scanning · Scan window ended without finding the Pod · 15 s
2026-12-06 21:46:30 · +539.031 s · Pod navigation · scanning · Retry scheduled · 30 s
2026-12-06 21:46:30 · +539.032 s · Pod navigation · retry wait · Phase changed
2026-12-06 21:47:00 · +569.049 s · Pod navigation · scanning · Phase changed
2026-12-06 21:47:15 · +584.060 s · Pod navigation · scanning · Scan window ended without finding the Pod · 15 s
2026-12-06 21:47:15 · +584.061 s · Pod navigation · scanning · Retry scheduled · 60 s
2026-12-06 21:47:15 · +584.061 s · Pod navigation · retry wait · Phase changed
2026-12-06 21:47:22 · Maps · waiting for fresh guidance · phone approval required
2026-12-06 21:47:22 · Pod guidance · maps approval needed
2026-12-06 21:48:15 · +644.069 s · Pod navigation · scanning · Phase changed
2026-12-06 21:48:15 · +644.161 s · Pod navigation · registering · Phase changed
2026-12-06 21:48:15 · +644.192 s · Pod navigation · connecting · Phase changed
2026-12-06 21:48:16 · +644.417 s · Pod navigation · connecting · Android reported the link connected · Android status 0
2026-12-06 21:48:16 · +644.418 s · Pod navigation · discovering · Phase changed
2026-12-06 21:48:16 · +644.850 s · Pod navigation · resuming · Phase changed
2026-12-06 21:48:16 · +645.053 s · Pod navigation · resuming · GATT write submitted · Write: setup
2026-12-06 21:48:16 · +645.054 s · Pod navigation · syncing clock · Phase changed
2026-12-06 21:48:16 · +645.258 s · Pod navigation · first ping · Phase changed
2026-12-06 21:48:17 · +645.471 s · Pod navigation · second ping · Phase changed
2026-12-06 21:48:17 · +645.675 s · Pod navigation · settling · Phase changed
2026-12-06 21:48:17 · +645.975 s · Pod navigation · ready · Phase changed
2026-12-06 21:48:17 · Compass · waiting for maps · maps active
2026-12-06 21:48:19 · +647.709 s · Pod navigation · ready · GATT write submitted · Write: keepalive
2026-12-06 21:48:29 · Maps · waiting for fresh guidance · source lost
2026-12-06 21:48:29 · Pod guidance · waiting for cue
2026-12-06 21:48:31 · Maps · waiting for fresh guidance · rerouting
2026-12-06 21:48:32 · Maps · waiting for fresh guidance · source lost
2026-12-06 21:48:37 · Maps · waiting for fresh guidance · rerouting
2026-12-06 21:48:37 · Maps · waiting for fresh guidance · source lost
2026-12-06 21:48:41 · Maps · waiting for fresh guidance · rerouting
2026-12-06 21:48:42 · Maps · waiting for fresh guidance · source lost
2026-12-06 21:48:42 · Maps · waiting for fresh guidance · invalid distance
2026-12-06 21:48:43 · Maps · waiting for fresh guidance · source lost
2026-12-06 21:48:47 · Maps · waiting for fresh guidance · rerouting
2026-12-06 21:48:47 · Maps · waiting for fresh guidance · source lost
2026-12-06 21:48:48 · Maps · waiting for fresh guidance · rerouting
2026-12-06 21:48:48 · Maps · waiting for fresh guidance · source lost
2026-12-06 21:48:51 · Maps · waiting for fresh guidance · rerouting
2026-12-06 21:48:51 · Maps · waiting for fresh guidance · source lost
2026-12-06 21:48:56 · Maps · waiting for fresh guidance · rerouting
2026-12-06 21:48:56 · Maps · waiting for fresh guidance · source lost
2026-12-06 21:49:00 · Maps · waiting for fresh guidance · rerouting
2026-12-06 21:49:00 · Maps · waiting for fresh guidance · source lost
2026-12-06 21:49:04 · Maps · waiting for fresh guidance · rerouting
2026-12-06 21:49:05 · Maps · waiting for fresh guidance · source lost
2026-12-06 21:49:08 · Maps · waiting for fresh guidance · phone approval required
2026-12-06 21:49:08 · Pod guidance · maps approval needed
2026-12-06 21:49:51 · Maps · waiting for fresh guidance · rerouting
2026-12-06 21:49:51 · Pod guidance · waiting for cue
2026-12-06 21:49:51 · Maps · waiting for fresh guidance · source lost
2026-12-06 21:49:52 · Maps · waiting for fresh guidance · phone approval required
2026-12-06 21:49:52 · Pod guidance · maps approval needed
2026-12-06 21:49:56 · Maps · waiting for fresh guidance · invalid distance
2026-12-06 21:49:56 · Pod guidance · waiting for cue
2026-12-06 21:49:58 · Maps · waiting for fresh guidance · rerouting
2026-12-06 21:49:58 · Maps · waiting for fresh guidance · source lost
2026-12-06 21:50:00 · Maps · waiting for fresh guidance · rerouting
2026-12-06 21:50:00 · Maps · waiting for fresh guidance · source lost
2026-12-06 21:50:05 · Maps · waiting for fresh guidance · rerouting
2026-12-06 21:50:05 · Maps · waiting for fresh guidance · source lost
2026-12-06 21:50:08 · Maps · waiting for fresh guidance · rerouting
2026-12-06 21:50:08 · Maps · waiting for fresh guidance · source lost
2026-12-06 21:50:09 · Maps · waiting for fresh guidance · phone approval required
2026-12-06 21:50:09 · Pod guidance · maps approval needed
2026-12-06 21:50:11 · Maps · waiting for fresh guidance · rerouting
2026-12-06 21:50:11 · Pod guidance · waiting for cue
2026-12-06 21:50:12 · Maps · waiting for fresh guidance · source lost
2026-12-06 21:50:13 · Maps · waiting for fresh guidance · phone approval required
2026-12-06 21:50:13 · Pod guidance · maps approval needed
2026-12-06 21:50:31 · Maps · waiting for fresh guidance · rerouting
2026-12-06 21:50:31 · Pod guidance · waiting for cue
2026-12-06 21:50:31 · Maps · waiting for fresh guidance · source lost
2026-12-06 21:50:33 · Maps · waiting for fresh guidance · rerouting
2026-12-06 21:50:33 · Maps · waiting for fresh guidance · source lost
2026-12-06 21:50:54 · Maps · waiting for fresh guidance · rerouting
2026-12-06 21:50:54 · Maps · waiting for fresh guidance · source lost
2026-12-06 21:51:01 · Maps · waiting for fresh guidance · rerouting
2026-12-06 21:51:01 · Maps · waiting for fresh guidance · source lost
2026-12-06 21:51:14 · Maps · waiting for fresh guidance · rerouting
2026-12-06 21:51:14 · Maps · waiting for fresh guidance · source lost
2026-12-06 21:51:15 · Maps · waiting for fresh guidance · rerouting
2026-12-06 21:51:15 · Maps · waiting for fresh guidance · source lost
2026-12-06 21:51:16 · Maps · waiting for fresh guidance · invalid distance
2026-12-06 21:51:17 · Maps · waiting for fresh guidance · phone approval required
2026-12-06 21:51:17 · Pod guidance · maps approval needed
2026-12-06 21:51:24 · Maps · waiting for fresh guidance · rerouting
2026-12-06 21:51:24 · Pod guidance · waiting for cue
2026-12-06 21:51:24 · Maps · waiting for fresh guidance · source lost
2026-12-06 21:51:25 · Maps · waiting for fresh guidance · invalid distance
2026-12-06 21:51:27 · Maps · waiting for fresh guidance · phone approval required
2026-12-06 21:51:27 · Pod guidance ·
```
