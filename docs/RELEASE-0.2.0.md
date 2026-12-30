# Seat Presets 0.2.0 · build 23

**Experimental live control.** This release sends real seat and mirror commands. The new timing, mirror directions and physical stopping behaviour still need a parked vehicle check. Keep the car in P with the parking brake applied, the driver door closed and travel clear. Keep physical controls within reach. Check both mirrors before driving.

- Tap a saved card for the seat. Hold to replace a position. Empty cards open Save.
- Tap **Mirrors** on a complete capture and confirm **Mirrors only** or **Seat and mirrors**. Home and child-lock shortcuts remain seat-only. Existing independent presets stay local. Native memory slots are untouched.
- A single load holds one direction per changed axis and verifies the settled reading between axes. No repeated stop/start pulses or automatic reverse correction. Stop stays visible during a load. The app can stop short when readings disagree, stall or arrive late.
- Switch the floating panel between Full and Compact without losing either favourite. Drag the header to move it. Close hides it for this park in the current session.
- Settings now offers **Set up seat access** when needed. **Allow seat movement** still controls movement. Developer tools includes timing and release details in the private report for optional ADB Lab transfer.

Install the live APK over the previous public build. The demo APK is a separate application for UI testing.
