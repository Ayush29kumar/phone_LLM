# Research notes

## Nothing Playground / Essential Apps (beta)
Source: https://playground.nothing.tech/, https://nothing.community/d/52739-essential-apps-enters-beta,
https://www.androidheadlines.com/2026/02/nothing-playground-ai-essential-apps-beta-launch.html

- Describe a mini-app or home-screen widget in plain language; an AI builder creates it.
- Editing one part regenerates only that part, so the app stays stable.
- Apps install as widgets or can be shared through "Essential Apps", a built-in hub.
- Beta is limited to Nothing Phone (3) and has restricted permissions; more device access planned.
- Examples: a workout planner using calendar and local weather.

## Claude phone widgets
Source: https://claude.com/resources/articles/make-widgets

- Prompt for a Home Screen widget (meeting prep, launch countdown, store orders, retro scoreboard).
- Each widget may use ONE connected app, or websites the user approves. Permission is asked first.
- Widgets can call the AI themselves (for example to summarise a meeting).
- Refresh every 15 to 60 minutes while the app is closed; pause after 7 days without opening.
- Android: scrollable lists, typing into a widget, match the wallpaper.
- Limits: no sharing yet; no health or finance connectors.

## What we copy
| Feature | Status here |
| --- | --- |
| Prompt to app, on device | done (Gemma 4 E2B, LiteRT-LM) |
| Edit by prompt | done |
| Real home-screen widget | planned |
| Periodic refresh | planned |
| One data source per widget, permission first | planned |
| Scroll / type / wallpaper colours | planned |
| Share through a hub | later |
