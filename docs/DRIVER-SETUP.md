# Experimental driver setup

Each driver can store optional display levels, projection choice and a preferred paired phone. The display and phone paths are independent of position capture. Existing presets need no conversion. The demo edits local preferences only.

[Build Your Profiles](https://github.com/chrisfriday/build-your-profiles/blob/e7203f320d4f143efee832f29b7e1b22681c1d44/SPEC.md) informed the choices. No third-party implementation or firmware is included. The code looks up named interfaces and checks the installed system packages, descriptors, method signatures and ranges. It does not guess transaction numbers. Unsupported interfaces and missing readings skip the relevant change. Compatibility on the target car is unverified.

| Choice | Behavior |
| --- | --- |
| HUD | Requires fitment, active HUD and readable levels. Height uses 1–21, brightness 1–11, rotation 1–11 only with supported mode. The app never powers on the HUD. |
| Cluster navigation | Changes the existing readable navigation display mode (1–4) with previously granted settings access. |
| Paired phone | Matches exactly one paired device using an installation-local salted digest. Requests BYD favourite and hands-free Bluetooth, then checks reported favourite and online state. No discovery, pairing or forced disconnect. |
| Android Auto or CarPlay | Opens the selected system launcher last. If a requested favourite cannot be verified, skips launch. Opening the app does not prove a connection or a successful handover. |

Display writes require a valid before reading and a changed target. Readback follows each write. A failed check never causes an automatic retry. Changes already made can persist if another field fails or the user cancels. The owner can restore them in BYD settings.

Apply requires a foreground action, fresh P and parking brake evidence and the shared operation lock. Leaving the app or losing focus cancels remaining work. With explicit per-driver opt-in, only the main Load driver action may follow a successful seat load. No startup, phone, panel, shortcut, mirror or import action applies these settings.

The local diagnostic report records field levels, checks and failure classes. It omits paired names, addresses, device keys and raw service replies containing identity. Backups exclude the paired-phone reference and permission to apply after loading. Imported files cannot enable either. Check each field separately while parked before opting into Load driver. Confirm the result on the car and keep unrelated controls unchanged.
