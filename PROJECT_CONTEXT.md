YASHORA AI VIDEO GENERATOR

PROJECT CONTEXT & DEVELOPMENT GUIDELINES

1. PROJECT IDENTITY

Project Name: Yashora AI Video Generator

Platform: Native Android Application

Primary Language: Kotlin

UI Framework: Jetpack Compose

Architecture: MVVM + Repository Pattern

Project Status: Existing Production Application — Optimization & Finalization Phase

Development Objective: Complete application optimization, quality assurance, stability improvements, and production-level finalization.

IMPORTANT:

This is an existing application with an established architecture and existing functionality.

The current source code is the single source of truth.

All future development must continue from the existing implementation.

Never rebuild, replace, or unnecessarily redesign the application.

---

2. TECHNOLOGY STACK

The existing project uses:

- Kotlin
- Jetpack Compose
- MVVM Architecture
- Repository Pattern
- StateFlow
- Kotlin Coroutines
- Material 3
- Dependency Injection
- AndroidX
- Retrofit
- OkHttp
- ExoPlayer
- MediaCodec
- MediaMuxer
- Canvas Rendering
- FFmpeg (where applicable)

Always inspect the existing Gradle configuration before introducing or modifying dependencies.

Do not upgrade existing technology versions without technical justification.

---

3. CURRENT APPLICATION FEATURES

The application currently includes:

AI Generation

- AI Script Generation
- AI Image Generation
- AI Voice Generation
- Subtitle Generation
- AI Provider Management

Video Creation

- Topic-to-Video Workflow
- Story and Script Editing
- Scene Management
- Image and Video Clip Support
- Audio Integration
- Timeline Editor
- Motion Effects
- Zoom and Pan Animation
- Caption and Subtitle Rendering
- Video Preview
- MP4 Export

Application Features

- Project Saving
- Project Management
- Settings
- Material 3 UI
- Local Media Storage
- AI Provider Configuration
- User API Key Management

Preserve all existing working features.

---

4. ARCHITECTURE — SOURCE OF TRUTH

The existing architecture is final.

Never rebuild the application.

Never replace the architecture.

Never create duplicate implementations.

Never unnecessarily rename packages.

Always reuse existing:

- Dependency Injection
- ViewModels
- Repository Layer
- Navigation
- Theme
- Retrofit
- OkHttp
- Network Layer
- API Clients
- Preferences
- Settings
- Logging
- Error Handling
- Utility Classes
- Common UI Components
- AI Infrastructure
- Rendering Pipeline
- Export Pipeline

Maintain the existing package structure and coding conventions.

Any architectural modification must have a clear technical justification.

---

5. VOICE PROVIDER — VOXELEVEN

VoxEleven is the existing native ElevenLabs integration.

Users provide their own ElevenLabs API keys.

The application must never distribute or expose API keys.

Existing functionality includes:

- API Key Validation
- Save and Connect
- Fetch Voices
- Refresh Voices
- Voice Cache
- Voice Search
- Voice Selection
- Favorite Voices
- Voice Preview
- Voice Settings
- Speech Generation
- Retry Requests
- Audio Preview
- Local Audio Storage

Generated audio must integrate with the existing rendering and export pipeline.

Never create a duplicate audio generation or rendering system.

---

6. SECURITY AND API KEY PROTECTION

API keys must:

- Remain on the local device.
- Never be uploaded to an unrelated backend.
- Never be logged.
- Never be included in analytics.
- Never be included in crash reports.
- Never be stored in plain text.
- Use appropriate encrypted local storage.
- Be removable by users.
- Remain masked in the UI.

Authorization headers and sensitive request information must never appear in logs.

Preserve the existing BYOK architecture.

---

7. CURRENT DEVELOPMENT PHASE

The project has moved into:

COMPLETE APP OPTIMIZATION, QUALITY ASSURANCE & PRODUCTION FINALIZATION.

The previously reported video export bugs have been fixed.

These include:

- Frozen final 5–6 seconds.
- Missing voice-over during export.
- Black-screen export issues.
- Unreliable export behavior.
- Missing or disconnected colorful caption preset.

Treat these issues as previously fixed, not as currently confirmed defects.

Do not rewrite the working export pipeline unnecessarily.

However, regression testing is mandatory to ensure that these fixes remain stable.

If a regression is discovered, investigate its actual root cause and fix it.

The current priority is improving the entire application.

---

8. PRODUCTION FINALIZATION OBJECTIVES

A. UI/UX Finalization

Audit all existing screens:

- Home Screen
- Topic Input
- Script Generator
- Script Editor
- Voice Generation
- Voice Selection
- Media Generation
- Timeline Editor
- Preview
- Export
- Project Management
- Settings

Improve:

- Visual consistency
- Spacing
- Typography
- Buttons
- Cards
- Icons
- Dialogs
- Bottom Sheets
- Loading States
- Error States
- Empty States
- Navigation
- Accessibility
- Responsive Layouts

Maintain the existing Yashora brand identity.

Do not introduce unnecessary redesigns.

B. Performance Optimization

Optimize:

- Application startup
- Main thread operations
- Memory usage
- CPU utilization
- Battery consumption
- Bitmap loading
- Media caching
- Image decoding
- Video playback
- Rendering
- Timeline performance
- Background tasks
- Coroutine management

Pay special attention to older and budget Android devices.

Avoid unnecessary bitmap duplication and memory allocation.

Prevent OutOfMemoryError and memory leaks wherever reasonably possible.

C. Jetpack Compose Optimization

Inspect:

- Unnecessary recompositions
- State management
- StateFlow collection
- Lifecycle awareness
- LazyColumn and LazyRow performance
- Navigation state
- Composable stability
- UI responsiveness

Ensure smooth scrolling and responsive user interactions.

D. Network Reliability

Audit:

- Retrofit
- OkHttp
- API requests
- Response parsing
- Timeouts
- Retry handling
- Rate limits
- Network failures
- Request cancellation
- Duplicate requests

Provide meaningful error messages and safe retry behavior.

E. Project and Data Management

Verify:

- Project creation
- Project saving
- Project reopening
- Project editing
- Project deletion
- Media storage
- Audio references
- Timeline persistence
- Caption persistence
- Recovery after application restart

Maintain backward compatibility with existing saved projects.

Prevent accidental deletion of active project assets.

F. Rendering and Export Stability

The existing rendering and export implementation must be preserved wherever possible.

Verify:

- Correct video frames
- Correct scene durations
- Voice-over synchronization
- Caption synchronization
- Audio track availability
- MP4 validity
- Encoder lifecycle
- MediaMuxer finalization
- Export cancellation
- Resource cleanup

Do not introduce a second rendering pipeline.

G. Application Stability

Inspect and fix:

- Crashes
- Unhandled exceptions
- Null pointer issues
- Memory leaks
- Resource leaks
- Coroutine cancellation problems
- Race conditions
- Invalid application states
- Silent failures
- Data loss

Every important operation must have proper loading, success, and failure states.

---

9. ANDROID DEVICE COMPATIBILITY

Maintain compatibility with the Android versions and devices currently supported by the application.

Pay special attention to:

- Low RAM devices
- Older processors
- Hardware encoder availability
- Hardware decoder availability
- OpenGL ES compatibility
- Different screen sizes
- Background execution
- Storage limitations

Use hardware acceleration where supported.

Provide safe fallbacks where necessary.

Do not sacrifice video quality unnecessarily.

---

10. CODE QUALITY AND BUILD REQUIREMENTS

Maintain the existing:

- Application ID
- Package Structure
- Gradle Configuration
- Kotlin Version
- Android Gradle Plugin
- SDK Configuration
- Manifest
- Dependencies
- Signing Configuration

Do not modify these unnecessarily.

Before completing any implementation:

- Check Kotlin compilation.
- Check Gradle build.
- Check imports.
- Check resource references.
- Check coroutine lifecycle.
- Check dependency compatibility.
- Check release build configuration.

Do not claim successful compilation unless the build has actually been executed successfully.

---

11. DEVELOPMENT WORKFLOW

All significant changes must follow this workflow.

PHASE 1 — PROJECT AUDIT

1. Read this PROJECT_CONTEXT.md completely.
2. Inspect the complete existing codebase.
3. Understand the existing architecture.
4. Inspect all major features.
5. Identify bugs and technical debt.
6. Identify performance bottlenecks.
7. Identify UI/UX inconsistencies.
8. Identify security risks.
9. Identify regression risks.

Do not modify source code during the initial audit.

PHASE 2 — OPTIMIZATION PLAN

Prepare a detailed report.

Classify issues:

- P0 — Critical stability, security, or data loss.
- P1 — Major functionality and performance.
- P2 — UI/UX and usability.
- P3 — Minor polish and maintainability.

Provide the proposed files and components to be modified.

PHASE 3 — APPROVAL

Wait for explicit user approval before implementing significant changes.

PHASE 4 — IMPLEMENTATION

Implement improvements incrementally.

Reuse existing implementations.

Avoid unnecessary dependencies.

Preserve existing functionality.

Build and verify after each logical group of modifications.

PHASE 5 — FINAL QA

Test the complete application workflow.

Run available automated tests.

Perform regression testing.

Verify the release build.

Report any testing limitations honestly.

---

12. REQUIRED DELIVERABLES

For every significant development task, provide:

- Problem Analysis
- Root Cause
- Proposed Solution
- Integration Plan
- Files Added
- Files Modified
- Files Removed
- Dependency Changes
- Gradle Changes
- Manifest Changes
- Architecture Notes
- Code-Level Explanation
- Patch / Diff
- Verification Steps
- Testing Results
- Performance Impact
- Remaining Issues

Do not report files as modified unless they were actually changed.

---

13. IMPORTANT DEVELOPMENT RULES

1. Always read PROJECT_CONTEXT.md before making code changes.
2. Always work inside the existing application.
3. Never rebuild the application.
4. Never replace working architecture.
5. Never duplicate existing functionality.
6. Never remove working features.
7. Never make unnecessary package changes.
8. Never introduce unnecessary dependencies.
9. Preserve backward compatibility.
10. Prioritize stability over adding new features.
11. Prioritize real performance improvements over cosmetic optimizations.
12. Never hide errors.
13. Never claim unverified fixes.
14. Keep the application maintainable.
15. Preserve all existing production functionality.

---

14. MAIN USER WORKFLOW

The complete application workflow must remain functional:

TOPIC INPUT
↓
AI SCRIPT GENERATION
↓
SCRIPT EDITING
↓
VOICE GENERATION
↓
IMAGE / VIDEO GENERATION
↓
TIMELINE EDITOR
↓
PREVIEW
↓
MP4 EXPORT
↓
PROJECT SAVING

All components must remain compatible with one another.

---

15. FINAL PROJECT GOAL

The objective is to make Yashora AI Video Generator a professional, stable, efficient, secure, and production-ready Android application.

The final application must provide:

- Professional UI/UX
- Smooth navigation
- Fast startup
- Efficient memory usage
- Reliable AI generation
- Reliable voice generation
- Correct media handling
- Smooth timeline editing
- Accurate video preview
- Reliable MP4 export
- Safe project management
- Robust error handling
- Strong security
- Budget-device compatibility
- Maintainable source code

MOST IMPORTANT:

The existing application is the source of truth.

Continue from the current implementation.

Optimize and finalize the existing Yashora AI Video Generator.

Never rebuild it unnecessarily.
