# Smart Eye 👁️

An on-device AI surveillance and classroom monitoring Android app built with Kotlin and Google MediaPipe. All AI inference runs locally on the phone — no cloud, no internet required.

Built and tested on Samsung Galaxy A55 (Exynos 1480 NPU).

---

## Features

### 🏫 Classroom Monitor Mode
- Real-time people counter
- Activity heatmap — tracks movement across the room, lights up where people move
- Attention monitoring — uses face landmark detection to calculate a live attention score %
- Green/yellow/red attention bar updates in real time

### 📋 Attendance Mode
- Automatically detects and numbers unique faces (Face 1, Face 2...)
- Logs entry time for each detected individual
- Exports a full session report as a text file

### 🔒 Surveillance Mode
- Detects people and phones in real time
- Vibration + on-screen alerts
- Manual SOS button — calls a configured number instantly
- Auto SOS call — triggers automatically after a configurable timer (default 10s) of continuous intrusion
- Yellow banner alert when phone use is detected

### 📊 Session Reports
- End of session summary for all modes
- Shows events with timestamps
- Saves as a .txt file to device storage

### ⚙️ Settings
- Configure SOS phone number
- Configure auto-call timer

---

## Tech Stack

| Component | Technology |
|---|---|
| Language | Kotlin |
| IDE | Android Studio |
| AI Framework | Google MediaPipe Tasks Vision |
| Object Detection Model | EfficientDet Lite2 (TFLite) |
| Face Detection Model | BlazeFace Short Range (TFLite) |
| Camera | CameraX |
| Live Streaming | NanoHTTPD (MJPEG) |
| UI Rendering | Android Canvas (custom overlays) |

---

## How It Works

Phone Camera → CameraX → MediaPipe Inference (NPU) → Annotated Overlay
↓
Detection Results
/        |        
Heatmap    Alerts &    Stream Server
Overlay    Vibration   (MJPEG via WiFi)

---

## Screenshots

<img width="1080" height="2340" alt="Screenshot_20260505_193428" src="https://github.com/user-attachments/assets/dad1ae48-54ba-499b-9306-b81c2b719370" />
<img width="1080" height="2340" alt="Screenshot_20260506_070207" src="https://github.com/user-attachments/assets/b76943a2-f4a1-4401-b4e2-d527cf314cc1" />
<img width="1080" height="2340" alt="Screenshot_20260505_193503" src="https://github.com/user-attachments/assets/1d970f59-f3a5-48ea-a528-f03a33857b28" />
<img width="1080" height="2340" alt="Screenshot_20260506_090255" src="https://github.com/user-attachments/assets/2c276ff9-b4c7-4a29-8a7b-00c676167d2e" />
<img width="1080" height="2340" alt="Screenshot_20260505_193526" src="https://github.com/user-attachments/assets/00af214e-a942-42db-8d0c-0d8769a25057" />


---

## Setup & Installation

1. Clone this repository
```bash
git clone https://github.com/dishankparmar03-svg/SmartEye.git
```
2. Open in Android Studio
3. Connect your Android device via USB with USB Debugging enabled
4. Click Run ▶

### Requirements
- Android 8.0 (API 26) or higher
- Camera permission
- Phone call permission (for SOS feature)

---

## Models Used

| Model | Source | Purpose |
|---|---|---|
| efficientdet_lite2.tflite | Google MediaPipe | Object & person detection |
| face_detection_short_range.tflite | Google MediaPipe | Face detection |

---

## Project Structure

app/
├── java/com/smarteye/app/
│   ├── HomeActivity.kt        # Mode selector screen
│   ├── MainActivity.kt        # Core camera + AI inference
│   ├── OverlayView.kt         # Canvas drawing (boxes, heatmap, attention bar)
│   ├── ReportActivity.kt      # End of session report
│   └── SettingsActivity.kt    # SOS number + timer config
└── assets/
├── efficientdet_lite2.tflite
└── face_detection_short_range.tflite

---

## Future Improvements

- [ ] Fix live MJPEG stream to laptop browser
- [ ] Improve face recognition accuracy for attendance
- [ ] Add night mode / low light detection
- [ ] Push notifications for alerts
- [ ] Multi-camera support

---

## Author

Made by Dishank Parmar
Built as a personal project to explore edge AI on Android.
