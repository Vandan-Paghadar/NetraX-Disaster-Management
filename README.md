# Disaster Monitoring & Severity Assessment System

A multi-hazard early warning and telemetry analysis system built with **Arduino**, **Python**, and a lightweight **Flask Web Dashboard**.

---

## Typography & Interface Design

* **Headings:** Source Serif 4
* **Body & Telemetry Data:** Work Sans
* **Subtitles, Captions & Device Metadata:** Libre Baskerville
* **Aesthetic Standard:** Clean, professional, editorial scientific interface without extraneous decorative elements or animations.

---

## System Architecture

```text
       ┌────────────────────────┐
       │     Arduino Uno        │
       │  (sketch_nov15a.ino)   │
       └───────────┬────────────┘
                   │
         [115200 Baud Serial]
                   │
                   ▼
       ┌────────────────────────┐
       │   Python Backend       │
       │   (app.py - Flask)     │
       │                        │
       │ • Stream Parser        │
       │ • Severity Engine      │
       │ • Emergency Protocols  │
       │ • Virtual Simulation   │
       └───────────┬────────────┘
                   │
             [HTTP / JSON]
                   │
                   ▼
       ┌────────────────────────┐
       │  HTML5 Web Dashboard   │
       │ (http://localhost:5000)│
       │                        │
       │ • Threat Assessment    │
       │ • Sensor Readouts      │
       │ • Time-Series Plot     │
       │ • Incident Event Log   │
       └────────────────────────┘
```

---

## Hardware Wiring & Sensor Channels

| Sensor | Arduino Pin | Monitored Hazard | Measurement Unit |
| :--- | :--- | :--- | :--- |
| **MPU-6050 / MPU-6500** | A4 (SDA), A5 (SCL), 5V, GND | **Seismic Vibration / Tremor** | Dynamic Acceleration Magnitude & Angular Velocity |
| **Water Level Sensor** | A0 (Analog), 5V, GND | **Flood Inundation & Rising Water** | $0 - 1023$ ADC counts ($0 - 100\%$) |
| **MQ-2 Gas / Smoke Sensor** | A1 (Analog), 5V, GND | **Combustible Gas & Smoke Density** | $0 - 1023$ ADC counts ($0 - 100\%$) |

---

## Severity Classification Thresholds

The backend continuously computes dynamic motion and environmental thresholds to classify hazard levels:

| Level | Classification | Dynamic Acceleration ($M_{dyn}$) | Water Level ($A0$) | Gas/Smoke ($A1$) | Actionable Guidance |
| :---: | :--- | :---: | :---: | :---: | :--- |
| **0** | **Normal (All Systems Nominal)** | $< 700$ | $< 120$ | $< 220$ | Continuous monitoring active. Normal baseline conditions. |
| **1** | **Advisory (Abnormal Reading)** | $700 - 2200$ | $120 - 300$ | $220 - 400$ | Minor anomaly detected. Heightened sensor sampling active. |
| **2** | **Warning (Elevated Risk)** | $2200 - 4500$ | $300 - 550$ | $400 - 650$ | Inspect surroundings. Shut off gas supply and clear pathways. |
| **3** | **Critical Emergency** | $\ge 4500$ | $\ge 550$ | $\ge 650$ | Immediate evacuation protocol: Drop, Cover, and Hold On (Seismic) / High ground (Flood). |

*Compound Hazard Rule: If two or more independent hazards reach Advisory status (Level 1), the system elevates to Warning (Level 2). Two or more at Level 2 elevate to Critical (Level 3).*

---

## Running the Application

### 1. Requirements
```bash
pip install -r requirements.txt
```

### 2. Flashing the Arduino
Flash [sketch_nov15a.ino](sketch_nov15a/sketch_nov15a.ino) using the Arduino IDE at **115200 baud**.

### 3. Launching the Backend
```bash
python app.py
```

### 4. Viewing the Dashboard
Navigate to:
```
http://127.0.0.1:5000
```
### 5. Alerts on Mobile
Open the App.apk on a mobile device and enter the address as per your computer:
```
http://{YOUR_IP}:5000
```


## License & Usage

Copyright © 2026 Vandan Paghadar. All Rights Reserved.

This repository is made public strictly for portfolio and showcase purposes. No permission is granted to copy, modify, distribute, or use this code—in whole or in part—for any commercial or non-commercial purpose without explicit written permission from the author.

