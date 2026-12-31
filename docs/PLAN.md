# Build plan

1. Basics: fix edit-mode state, GPU backend with CPU fallback, shorter prompt, live preview.
2. Real widgets: model emits a small JSON layout; an AppWidgetProvider draws it natively
   (widgets cannot run JavaScript). Full HTML apps still open in the app.
3. Data and refresh: WorkManager every 15 to 60 minutes. Start with data that needs no
   permission (time, countdown, counters, local lists, battery, calendar).
4. Permissions: one declared source per widget, asked at runtime. No INTERNET until an
   allowlist per widget exists.
5. Interaction: scrollable lists, tap actions, typing, wallpaper colours.
6. Starter prompts: meeting prep, launch countdown, scoreboard.
