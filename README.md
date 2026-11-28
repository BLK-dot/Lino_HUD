# Lino HUD

Lino is an Android home-screen launcher concept with a futuristic, minimal interface. The visual direction is intentionally restrained: dark surfaces, subtle blue/cyan accents, clear typography, and components that are easy to customize.

## Initial technical direction

- Platform: Android
- Language: Kotlin
- UI: Jetpack Compose with Material 3
- Application module: `app`
- Package: `com.blkdot.linohud`

## First milestone

Create a buildable Android application shell with:
- A minimal HUD home screen
- A small set of reusable Compose components
- Centralized colors and dimensions
- A layout that can be extended without redesigning the whole application

## Design principles

1. Minimal, not visually overloaded.
2. High contrast and readable text.
3. Blue/cyan accents used sparingly.
4. Reusable components and centralized theme values.
5. No unnecessary permissions.

## Development notes

The first milestone is a launcher-style interface prototype. Setting it as the system's default home app and adding app discovery, voice, or assistant services will be separate milestones and will require explicit Android permissions and on-device testing.

## Build

Open the repository in Android Studio, allow Gradle sync, then run the `app` configuration on an Android device or emulator. A Gradle wrapper will be added in a later step when its binary wrapper JAR can be supplied and verified.