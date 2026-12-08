# Smart Eye 👁️

### Intelligent Classroom Monitoring powered by Edge AI

![Version](https://img.shields.io/badge/Version-1.3.1-blue)
![Platform](https://img.shields.io/badge/Platform-Android-green)
![Language](https://img.shields.io/badge/Language-Kotlin-purple)
![AI](https://img.shields.io/badge/AI-On--Device-orange)

Smart Eye is an Edge AI-powered Android application designed
to simplify classroom management, automate observed attendance
tracking and provide classroom activity analytics.

The application processes live camera feeds and prerecorded
videos directly on the smartphone, without requiring cloud
inference or expensive dedicated hardware.

Developed using Kotlin, Google MediaPipe and TensorFlow Lite.

Built and tested on Samsung Galaxy A55.

---

## 🎯 Problem Statement

Traditional classroom management involves:

- Time-consuming manual attendance.
- Limited visibility into classroom engagement.
- Difficulty identifying potential distractions.
- Expensive dedicated monitoring infrastructure.
- Dependence on cloud-based monitoring solutions.

Smart Eye addresses these challenges through an accessible,
on-device computer vision application.

---

## ✨ Key Features

### 🏫 Classroom Monitor

Designed to assist teachers in understanding classroom activity.

- Real-time person detection and counting.
- Individual person tracking with temporary session IDs.
- Live head-orientation-based attention estimates.
- Individual attention statistics.
- Face assessment coverage indicator.
- Movement heatmap visualization.
- Mobile phone detection and person association.
- Average and peak classroom occupancy.
- Classroom attention and occupancy trends.
- Detailed individual reports with face photographs.

### 📋 Attendance Keeper

Designed to simplify attendance monitoring throughout a session.

- Automatic person detection and tracking.
- Photographic attendance register.
- Individual first and last observed timestamps.
- Estimated observed presence duration.
- Possible late arrival and early departure indicators.
- Individual presence intervals.
- Manual renaming and correction of attendance records.
- Structured Excel attendance reports.

### 🔒 Surveillance Mode

- Real-time person and mobile phone detection.
- Visual and vibration alerts.
- Manual SOS calling.
- Configurable automatic SOS timer.
- Local Wi-Fi monitoring dashboard.

Automatic SOS calling is disabled during recorded video analysis.

---

## 🎥 Dual Input Support

Smart Eye supports two input sources:

| Input | Description |
|---|---|
| Live Camera | Real-time camera monitoring using CameraX |
| Video File | Analysis of prerecorded videos from device storage |

Video playback and AI inference operate independently,
allowing smooth playback while selected frames are analysed
in the background.

---

## 🧠 Intelligent Post-Processing

Smart Eye includes a post-processing pipeline that refines
collected observations after a monitoring session.

- Duplicate track consolidation.
- Automatic facial similarity comparison.
- Multiple face samples per tracked individual.
- Clothing and movement-based continuity checks.
- Best-quality face snapshot selection.
- Blurred face filtering.
- Unreliable detection filtering.
- Statistical recalculation after merging.
- Preservation of original detection records.

### Manual Report Review

Users can:

- Merge duplicate records.
- Rename individuals.
- Exclude incorrect entries.
- Restore excluded entries.
- Undo automatic merging.
- Reset report modifications.

Automatic matching is not always accurate, so manual review
remains available before exporting reports.

---

## 🔍 Deep Analysis

Recorded videos support an optional Deep Analysis mode.

Unlike ordinary playback analysis, Deep Analysis processes
frames at regular intervals independently of playback speed.

This allows the application to collect additional observations,
attempt to recover missing face photographs and improve
report completeness.

---

## 📊 Professional Report Generation

Reports are generated according to the selected monitoring mode.

### Classroom Report

- Session summary.
- Individual face photographs.
- Individual attention estimates.
- Phone detection observations.
- Classroom occupancy statistics.
- Attention trend graph.
- Occupancy trend graph.

### Attendance Report

- Session summary.
- Photographic attendance register.
- First and last observed timestamps.
- Estimated presence duration.
- Presence intervals.
- Possible late arrival and early departure indicators.

### Export Formats

| Format | Supported |
|---|---|
| Microsoft Excel (.xlsx) | ✅ |
| Microsoft Word (.docx) | ✅ |
| PDF (.pdf) | ✅ |
| Plain Text (.txt) | ✅ |

Users can select their preferred storage destination or share
reports directly through the Android sharing menu.

### Excel Export Options

**Presentation Report**

A clean, professionally formatted workbook designed for
teachers and presentation purposes.

**Detailed Audit Report**

Includes raw tracking data, processing logs, diagnostic
information and unresolved records for technical evaluation.

---

## 🏗️ System Architecture

```mermaid
flowchart TD
    A[Live Camera] --> C[Frame Preprocessing]
    B[Recorded Video] --> C
    C --> D[Object Detection]
    C --> E[Face Detection]
    D --> F[Individual Tracking]
    E --> F
    F --> G[Real-Time Visual Overlay]
    F --> H[Session Data Collection]
    H --> I[Intelligent Post-Processing]
    I --> J[Duplicate Cleanup]
    J --> K[Manual Report Review]
    K --> L[Excel / PDF / Word / TXT]
```

---

## 🛠️ Tech Stack

| Component | Technology |
|---|---|
| Programming Language | Kotlin |
| Development Environment | Android Studio |
| User Interface | Android XML |
| AI Framework | Google MediaPipe Tasks Vision |
| Object Detection | EfficientDet Lite2 |
| Face Detection | BlazeFace Short Range |
| Facial Feature Comparison | MobileFaceNet |
| AI Runtime | TensorFlow Lite / LiteRT |
| Live Camera | CameraX |
| Video Playback | Android MediaPlayer |
| Local Streaming | NanoHTTPD / MJPEG |
| Visual Rendering | Android Canvas |
| Tracking | Custom multi-person tracking |
| Post-Processing | Similarity and continuity-based consolidation |

---

## 🤖 AI Models Used

| Model | Purpose |
|---|---|
| efficientdet_lite2.tflite | Person and object detection |
| face_detection_short_range.tflite | Face and facial landmark detection |
| mobilefacenet.tflite | Session-level facial feature comparison |

Smart Eye uses pretrained AI models combined with custom
tracking, analytical and report-generation algorithms.

---

## 📱 Screenshots

The following screenshots show earlier versions of Smart Eye.

<p align="center">
<img width="220" alt="Smart Eye Home Screen" src="https://github.com/user-attachments/assets/dad1ae48-54ba-499b-9306-b81c2b719370" />
<img width="220" alt="Smart Eye Monitoring Interface" src="https://github.com/user-attachments/assets/b76943a2-f4a1-4401-b4e2-d527cf314cc1" />
<img width="220" alt="Smart Eye Detection Interface" src="https://github.com/user-attachments/assets/1d970f59-f3a5-48ea-a528-f03a33857b28" />
</p>

<p align="center">
<img width="220" alt="Smart Eye Application Interface" src="https://github.com/user-attachments/assets/2c276ff9-b4c7-4a29-8a7b-00c676167d2e" />
<img width="220" alt="Smart Eye Application Features" src="https://github.com/user-attachments/assets/00af214e-a942-42db-8d0c-0d8769a25057" />
</p>

---

## 🚀 Setup & Installation

### 1. Clone the repository

```bash
git clone https://github.com/dishankparmar03-svg/SmartEye.git
```

### 2. Open the project

Open the cloned project in Android Studio.

### 3. Sync Gradle

Allow Android Studio to download the required dependencies.

### 4. Connect an Android device

Enable Developer Options and USB Debugging.

### 5. Run the application

Select the connected device and click Run.

### Permissions

- Camera permission for live monitoring.
- Phone call permission for SOS functionality.
- User-selected file access for video analysis and reports.

---

## 📁 Project Structure

```text
app/
└── src/main/
    ├── java/com/smarteye/app/
    │   ├── HomeActivity.kt
    │   ├── MainActivity.kt
    │   ├── OverlayView.kt
    │   ├── ReportActivity.kt
    │   ├── SettingsActivity.kt
    │   ├── PersonTracker.kt
    │   ├── FaceAutoMerge.kt
    │   ├── FaceMergeLogic.kt
    │   ├── ContinuityMerge.kt
    │   ├── DeepVideoScan.kt
    │   ├── PostProcessing.kt
    │   ├── ReportCleanup.kt
    │   ├── PersonWorkbook.kt
    │   ├── PresentationWorkbook.kt
    │   ├── SessionMetrics.kt
    │   └── Insets.kt
    ├── assets/
    │   ├── efficientdet_lite2.tflite
    │   ├── face_detection_short_range.tflite
    │   └── mobilefacenet.tflite
    ├── res/
    └── AndroidManifest.xml
```

---

## 🔐 Privacy & Responsible Use

- AI inference runs locally on the device.
- No compulsory cloud processing.
- Temporary person IDs are used instead of a permanent
  student identity database.
- Reports can contain facial photographs and personal
  observations.
- Monitoring should only be performed with appropriate
  permission and consent.

Smart Eye is an AI-assisted decision-support tool, not a
replacement for human judgement.

Attention estimates are based on observable head orientation,
not actual mental concentration.

Phone detection does not establish phone misuse, and absence
from the camera frame does not necessarily establish absence
from the classroom.

---

## ⚠️ Current Limitations

- Tracking accuracy decreases in crowded environments.
- Distant and obstructed faces may be difficult to assess.
- Temporary person IDs may change across tracking gaps.
- Automatic duplicate merging may miss or incorrectly
  consolidate records.
- Performance depends on device hardware and video quality.
- Formal accuracy benchmarking remains future work.

---

## 📈 Version History

| Version | Major Improvements |
|---|---|
| 1.0 | Individual tracking and multi-format reports |
| 1.1 | Improved motion and appearance-based tracking |
| 1.2 | Intelligent report post-processing |
| 1.2.1 | Improved face capture and quality selection |
| 1.2.2 | Automatic duplicate consolidation |
| 1.2.3 | Deep Analysis and diagnostic reports |
| 1.3 | Specialised classroom and attendance reports |
| 1.3.1 | Improved attention estimation and assessment coverage |

---

## 🔮 Future Scope

- [ ] Advanced multi-person tracking.
- [ ] Improved distant-face detection.
- [ ] Better duplicate consolidation.
- [ ] Multi-camera monitoring.
- [ ] Low-light detection optimization.
- [ ] Institutional ERP and LMS integration.
- [ ] Formal accuracy and performance benchmarking.
- [ ] Enhanced privacy and report access controls.

---

## 🎓 Academic Project

**SMART EYE: Edge-AI Surveillance**

K.J. Somaiya Institute of Technology, Mumbai

Department of Artificial Intelligence and Data Science

**Group 03**

- Dishank Parmar
- Jiya Trivedi
- Shaikh Khushi Zehra

**Project Guide:** Prof. Vaishali Wadhe

---

## 👨‍💻 Developer

**Dishank Parmar**

Developed as an academic project exploring practical
applications of Edge AI, computer vision and Android
development.

[GitHub Profile](https://github.com/dishankparmar03-svg)

---

**Smart Eye — Turning ordinary camera footage into meaningful insights.**