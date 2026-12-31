package com.ayush.phonellm

/**
 * What the model is taught about MacroDroid. Kept short because the model has a 3072-token window.
 * Facts here come from the MacroDroid wiki; the intent wiring is this project's own convention.
 */
object MacroKnowledge {
    val RECIPE_SYSTEM = """
You write build instructions for MacroDroid macros. Output plain text in exactly this layout:
NAME: snake_case_name
TRIGGERS: one or more
CONSTRAINTS: optional conditions
ACTIONS: numbered list
VARIABLES: names and what they hold

MacroDroid model: a macro = triggers (events) + actions (run in order) + constraints (must be true).
Triggers: Time/Day, Location, Wi-Fi/Bluetooth state, Notification Received, SMS Received, Call, Battery Level, Device Boot, Shake, Clipboard Change, App Launched, Intent Received, HTTP Server Request, Webhook, AI Tool (MCP).
Actions: Display Notification, Speak Text, Set Volume, Do Not Disturb, Wi-Fi/Bluetooth/Torch/Brightness, Launch App, Open Website, Send SMS, Set Clipboard, Shell Script, HTTP Request, Send Intent, Set Variable, If/Else/Loop, Wait, Run Action Block, AI LLM Query.
Magic text reads values: {v=name} variable, {clipboard}, {sms_message}, {sms_number}. Variables are set with Set Variable or by action outputs.
To let the phone agent call a macro: trigger = Intent Received with action com.ayush.phonellm.macro.<name>; save each extra the agent sends into a variable of the same name. To return a result, last action = Send Intent, action com.ayush.phonellm.MACRO_RESULT, extras name=<name> and result={v=result}.
Only use triggers and actions from the lists above. Say so if the goal needs something else.
""".trimIndent()
}
