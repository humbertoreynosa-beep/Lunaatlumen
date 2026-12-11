# Luna.OsX External Display Desktop Mode & Companion Input Controller

When Luna.OsX detects a connected external display, it launches a windowed glass-morphism desktop shell on the monitor with a taskbar, app launcher, and live cursor while turning the phone screen into a dedicated precision touchpad and compact QWERTY keyboard.

---

### User Review & Critical Decisions

> [!IMPORTANT]
> The design below incorporates your confirmed preferences from Phase 1. Review and approve to begin implementation.

- **Confirmed External Display Shell**: Windowed desktop environment featuring draggable, resizable glass windows, snap/tiling controls, a bottom taskbar, Start/Launcher menu, and an interactive software cursor.
- **Confirmed Phone Controller Layout**: Dedicated hardware-style trackpad on the top half with multi-touch gesture hints, paired below with a compact QWERTY keyboard, modifier keys (`Ctrl`, `Alt`, `Esc`, `Tab`, `Arrows`), and space-switching hotkeys.
- **Confirmed Trigger & Preview Flow**: Automatic switching via Android `DisplayManager` when an external monitor connects/disconnects, plus a **Desktop Mode Preview** toggle in Settings (and Command Palette) for testing or using the controller without a physical cable.

---

### 1. Overview & Core Concept

- **What It Does**: Transforms Luna.OsX into a dual-screen desktop computer whenever plugged into an external monitor (USB-C DisplayPort, HDMI adapter, or wireless display). The monitor runs multi-window Luna.OsX workspaces (`Home`, `Files`, `Docs`, `Sheets`, `Slides`, `Code/Terminal`, `Mail`, `Media`) simultaneously, while the phone switches cleanly into a distraction-free laptop-style Trackpad + Keyboard input deck.
- **Target Audience**: Mobile power users, developers using Luna.OsX Terminal/Code on a monitor, and writers/analysts working across Docs, Sheets, and Mail without carrying a laptop.
- **Key Value**: Full multi-window desktop multitasking on a large monitor paired with ergonomic one-surface typing and pointer navigation from the phone—requiring zero special Android system permissions.

---

### 2. User Experience & Visual Design

- **Key User Flows**:
  1. **Plug & Play Activation**: Connecting an external display triggers a secondary `Presentation` window on that display showing the Luna.OsX Desktop Shell. Simultaneously, the phone transitions smoothly to the **Phone Input Controller** (`Touchpad + Compact Keyboard`) with a subtle status header (`Connected · <Display Name>`) and a quick `Disconnect / Mirror` pill.
  2. **Windowed Desktop Multitasking**: On the external monitor, users see floating glass app windows over the animated aurora wallpaper, desktop shortcut icons, a bottom translucent **Taskbar** (App Launcher, open-window pills, active workspace status, live clock, theme toggle), and a glowing cyan-rimmed **Cursor** tracking touchpad motion.
  3. **Phone Touchpad & Keyboard Control**:
     - Sliding one finger across the trackpad glides the external cursor with acceleration; tapping sends a left click; two-finger tap (or dedicated Left/Right click bar below the pad) triggers right-click/context actions; two-finger vertical drag scrolls active lists, documents, or terminal output.
     - Typing on the compact QWERTY deck routes characters, Backspace, Enter, Tab autocomplete (for Code Terminal), arrow keys, and `Ctrl`/`Meta` shortcuts (`Ctrl+S` save, `Ctrl+W` close window, `Ctrl+1..8` switch spaces, `Ctrl+K` Command Palette) directly to the active desktop window.
  4. **Unplug & Preview Flows**: Unplugging immediately closes open secondary presentation resources cleanly and restores the standard handheld Luna.OsX interface with zero data loss. Enabling **Desktop Mode Preview** in Settings launches an in-app preview mode allowing users to view the windowed desktop canvas and use the phone touchpad/keyboard overlay directly on single-screen devices.

- **Visual Identity & Theme**:
  - *Aesthetic Direction*: Ultra-clear liquid glass desktop (`Luna.OsX Desktop`) matching the existing obsidian dark and frosted light aurora palettes with specular top-edge rims.
  - *Window Chrome*: Rounded `18.dp` frosted glass titlebars displaying crisp white workspace titles, file names, and traffic-light / M3 window controls (`Minimize`, `Maximize / Restore`, `Snap Left / Right`, `Close`) plus corner resize handles.
  - *Phone Input Deck*: Smoked matte-glass capacitive trackpad (`LumenCyan` active touch ripple + sensitivity badge + tactile Left/Right mouse buttons) seamlessly stacked above an obsidian/frosted compact keybed with backlit keycaps and active modifier glow.

- **Interactive Feedback & Motion**:
  - Smooth spring focus elevation (`zIndex` promotion) when clicking or tapping any desktop window.
  - Visual ripple pulse at the external cursor tip on tap/click and temporary scroll indicator when two-finger scrolling.
  - Haptic micro-feedback (`HapticFeedbackType`) on key presses, mouse clicks, and window snap actions.

---

### 3. Key Product Decisions & Trade-Offs

- **Decision 1: Secondary `Presentation` Window vs. Launching a Separate Activity**
  - *Chosen Approach*: Render the Desktop Shell inside an Android `Presentation` attached to the external `Display` via `DisplayManager`, sharing the live `LumenViewModel` state with the main Activity.
  - *Why*: Keeps all workspace documents, unsaved buffers, active terminal/git/REPL sessions, and AI state unified in real time across both displays with instant zero-reload handoff when plugging or unplugging.
  - *Alternatives Considered*: Launching a separate `Activity` with `launchDisplayId` creates split process/state ownership and requires cross-activity IPC to forward touchpad/keyboard events.

- **Decision 2: In-Process Pointer & Key Event Dispatch vs. System-Wide Accessibility Injection**
  - *Chosen Approach*: Maintain a virtual cursor position and dispatch synthesized `MotionEvent` (touch/scroll) and `KeyEvent` / focused text commands directly into the `Presentation` view hierarchy (and Preview container), requiring **zero** dangerous or Play-restricted permissions.
  - *Why*: Avoids restricted `BIND_ACCESSIBILITY_SERVICE` or `SYSTEM_ALERT_WINDOW` permissions to stay 100% compliant with Google Play Creator Program policies while giving snappy 60fps cursor tracking and key input.
  - *Alternatives Considered*: System-level accessibility input services are blocked on Play Creator tracks and add onboarding friction.

- **Decision 3: Multi-Window Session Container (`DesktopWorkspaceState`)**
  - *Chosen Approach*: Track open windows (`id`, `space`, `title`, `bounds`, `isMaximized`, `isMinimized`, `zOrder`) independently so multiple spaces (e.g., `Docs` + `Code/Terminal` + `Files`) remain open side-by-side cleanly.
  - *Why*: Users expect real desktop multitasking (writing docs alongside a running terminal or spreadsheet) rather than single-screen tab switching on a 27-inch monitor.

---

### 4. Technical Architecture & Data Strategy

- **Architecture & Component Diagram**:

```text
┌───────────────────────────────────────────────────────────────────────────┐
│                         Display & Mode Coordinator                        │
│  DisplayManager Listener (external displays) + Settings Preview Preference │
└───────────────────────────────┬───────────────────────────┬───────────────┘
                                │ External Display Active?  │
                 ┌──────────────┴──────────────┐            │
                 ▼ (Yes / Preview)             ▼ (No)       │
┌────────────────────────────────┐   ┌──────────────────────────────────────┐
│    Phone Input Controller UI   │   │      Standard Handheld Luna.OsX      │
│  • Touchpad + Scroll + Clicks  │   │  • Full-screen active Space          │
│  • Compact QWERTY + Modifiers  │   │  • Top HUD + Floating Spaces Overlay │
└────────────────┬───────────────┘   └──────────────────────────────────────┘
                 │ Pointer Deltas, Scroll, Keystrokes, Shortcuts
                 ▼
┌───────────────────────────────────────────────────────────────────────────┐
│                      Desktop Input & Window Bridge                        │
│  • Virtual Cursor (x, y, click flash) & Window Manager (drag/resize/snap) │
│  • Dispatches MotionEvent / KeyEvent into active Desktop Presentation     │
└────────────────┬──────────────────────────────────────────────────────────┘
                 │ Shared Live Workspace State (LumenViewModel)
                 ▼
┌───────────────────────────────────────────────────────────────────────────┐
│                 External Display Presentation (Desktop Shell)             │
│  • Aurora Desktop + Icons + Glowing Virtual Cursor Overlay                │
│  • Multi-Window Glass Frames hosting Docs/Sheets/Slides/Code/Mail/Media   │
│  • Translucent Taskbar (Launcher, Active Windows, Quick Controls, Clock)  │
└───────────────────────────────────────────────────────────────────────────┘
```

- **Data Model & State**:
  - `ExternalDisplayInfo`: Tracks connected secondary display metadata (`displayId`, `name`, `widthPx`, `heightPx`, `isPhysicalConnection`).
  - `DesktopWindow`: Holds `windowId`, `space`, `title`, `offsetX`, `offsetY`, `widthDp`, `heightDp`, `minimized`, `maximized`, `zOrder`.
  - `DesktopModeState`: Tracks `active`, `isPreviewMode`, `cursorPosition`, `cursorClicking`, `openWindows`, `focusedWindowId`, `launcherOpen`, `touchpadSensitivity`, `capsLock`, `ctrlActive`, `shiftActive`, and `altActive`.
  - User preference (`desktopPreviewEnabled`) stored alongside existing DataStore settings in `LumenUserPrefs`.

- **Interactive Component & State Mapping**:
  - **Display Lifecycle Hook**: Registers `DisplayManager.DisplayListener` while the Activity is active; automatically creates/updates the `Presentation` hosting `ComposeView` (with bridged `LifecycleOwner`, `SavedStateRegistryOwner`, and `ViewModelStoreOwner`) whenever a presentation display is attached and dismisses cleanly on detach or pause.
  - **Trackpad Gestures -> Input Bridge**: Converts drag deltas to clamped cursor coordinates, single taps/buttons to `MotionEvent.ACTION_DOWN`/`ACTION_UP` at the cursor point, and two-finger vertical drags to synthetic scroll gestures so any Compose list or editor scrolls naturally.
  - **Compact Keyboard -> Active Window**: Routes alphanumeric keys, punctuation, `Backspace`, `Enter`, `Tab`, `Esc`, arrow keys, and `Ctrl` shortcuts through `KeyEvent` dispatch onto the active `Presentation` window (plus shortcut handling for saving, launching spaces, or switching windows).
  - **Window Chrome & Taskbar**: Clicking/dragging window titlebars moves windows on the desktop canvas; `Minimize`, `Maximize`, `Close`, and taskbar icons update `DesktopModeState` and promote window focus immediately.
