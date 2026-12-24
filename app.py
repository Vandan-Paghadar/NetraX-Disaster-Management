"""
Flask Disaster Management Backend & Severity Level Recognizer
Connects to Arduino (sketch_nov15a.ino) over Serial (115200 baud)
Parses MPU6050 (Acceleration + Gyro), Water Sensor (A0), and MQ-2 Gas/Smoke (A1)
Computes real-time multi-hazard severity levels and serves an interactive web dashboard.
"""

import math
import os
import re
import threading
import time
from collections import deque
from datetime import datetime

from flask import Flask, jsonify, render_template, request

try:
    import serial
    import serial.tools.list_ports
    SERIAL_AVAILABLE = True
except ImportError:
    SERIAL_AVAILABLE = False

app = Flask(__name__)

# ==========================================
# CONFIGURATION & THRESHOLDS
# ==========================================
DEFAULT_BAUD = 115200
HISTORY_MAXLEN = 40
ALERT_LOG_MAXLEN = 50

# Threshold configurations (adjustable via UI)
THRESHOLDS = {
    "earthquake": {
        "advisory": 700,      # Dynamic acceleration magnitude
        "warning": 2200,
        "critical": 4500,
        "gyro_advisory": 80,  # Rotational velocity magnitude
        "gyro_warning": 250,
        "gyro_critical": 500,
    },
    "flood": {
        "advisory": 120,      # Analog water level reading (0-1023)
        "warning": 300,
        "critical": 550,
    },
    "fire_gas": {
        "advisory": 220,      # MQ-2 analog reading (0-1023)
        "warning": 400,
        "critical": 650,
    }
}

# ==========================================
# GLOBAL STATE
# ==========================================
state_lock = threading.Lock()

current_telemetry = {
    "timestamp": time.time(),
    "formatted_time": datetime.now().strftime("%H:%M:%S"),
    "mpu_connected": True,
    "ax": 0,
    "ay": 0,
    "az": 0,
    "gx": 0,
    "gy": 0,
    "gz": 0,
    "water": 0,
    "gas": 0,
}

current_severity = {
    "overall_level": 0,             # 0=Safe, 1=Advisory, 2=Warning, 3=Critical
    "overall_status": "NORMAL / SAFE",
    "overall_color": "#10b981",     # Green
    "primary_hazard": "None",
    "earthquake": {
        "level": 0,
        "status": "Stable",
        "magnitude": 0.0,
        "gyro_mag": 0.0,
        "color": "#10b981"
    },
    "flood": {
        "level": 0,
        "status": "Dry / Normal",
        "level_value": 0,
        "percentage": 0,
        "color": "#10b981"
    },
    "fire_gas": {
        "level": 0,
        "status": "Clean Air",
        "gas_value": 0,
        "percentage": 0,
        "color": "#10b981"
    },
    "guidance": ["All sensor parameters within normal thresholds.", "System active and scanning for anomalies."],
    "alert_sound": False
}

history_data = {
    "timestamps": deque(maxlen=HISTORY_MAXLEN),
    "eq_magnitude": deque(maxlen=HISTORY_MAXLEN),
    "water_level": deque(maxlen=HISTORY_MAXLEN),
    "gas_level": deque(maxlen=HISTORY_MAXLEN),
}

alert_log = deque(maxlen=ALERT_LOG_MAXLEN)
last_logged_severity = 0
alert_counter = 0

# Serial Connection
serial_state = {
    "connected": False,
    "port": None,
    "baudrate": DEFAULT_BAUD,
    "mode": "disconnected",       # "serial", "simulation", "disconnected"
    "last_error": None,
    "simulation_scenario": "normal"
}

serial_instance = None
serial_thread = None
simulation_thread = None
stop_threads = threading.Event()

# ==========================================
# DISASTER SEVERITY ENGINE
# ==========================================
def calculate_severity(telemetry):
    """
    Evaluates individual and composite disaster severity levels based on sensor inputs.
    Level 0: Normal / Safe (Green)
    Level 1: Advisory / Watch (Yellow)
    Level 2: Warning / High Alert (Orange)
    Level 3: Critical Emergency (Red)
    """
    ax = telemetry.get("ax", 0)
    ay = telemetry.get("ay", 0)
    az = telemetry.get("az", 0)
    gx = telemetry.get("gx", 0)
    gy = telemetry.get("gy", 0)
    gz = telemetry.get("gz", 0)
    water = telemetry.get("water", 0)
    gas = telemetry.get("gas", 0)
    mpu_ok = telemetry.get("mpu_connected", True)

    # 1. Earthquake Severity
    # Isolate dynamic acceleration from 1g baseline if uncentered
    if abs(az) > 8000:
        az_dyn = abs(az) - 16384
    else:
        az_dyn = az

    eq_mag = round(math.sqrt(ax**2 + ay**2 + az_dyn**2), 1)
    gyro_mag = round(math.sqrt(gx**2 + gy**2 + gz**2), 1)

    eq_cfg = THRESHOLDS["earthquake"]
    if not mpu_ok:
        eq_level = 0
        eq_status = "Sensor Offline"
        eq_color = "#64748b"
    elif eq_mag >= eq_cfg["critical"] or gyro_mag >= eq_cfg["gyro_critical"]:
        eq_level = 3
        eq_status = "CRITICAL EARTHQUAKE"
        eq_color = "#ef4444"
    elif eq_mag >= eq_cfg["warning"] or gyro_mag >= eq_cfg["gyro_warning"]:
        eq_level = 2
        eq_status = "EARTHQUAKE WARNING"
        eq_color = "#f97316"
    elif eq_mag >= eq_cfg["advisory"] or gyro_mag >= eq_cfg["gyro_advisory"]:
        eq_level = 1
        eq_status = "TREMOR ADVISORY"
        eq_color = "#eab308"
    else:
        eq_level = 0
        eq_status = "STABLE / SAFE"
        eq_color = "#10b981"

    # 2. Flood Severity
    fl_cfg = THRESHOLDS["flood"]
    water_pct = min(100, round((water / 1023.0) * 100, 1))
    if water >= fl_cfg["critical"]:
        fl_level = 3
        fl_status = "FLASH FLOOD CRITICAL"
        fl_color = "#ef4444"
    elif water >= fl_cfg["warning"]:
        fl_level = 2
        fl_status = "WATER RISING WARNING"
        fl_color = "#f97316"
    elif water >= fl_cfg["advisory"]:
        fl_level = 1
        fl_status = "MOISTURE DETECTED"
        fl_color = "#eab308"
    else:
        fl_level = 0
        fl_status = "DRY / SAFE"
        fl_color = "#10b981"

    # 3. Fire & Gas Leak Severity
    gas_cfg = THRESHOLDS["fire_gas"]
    gas_pct = min(100, round((gas / 1023.0) * 100, 1))
    if gas >= gas_cfg["critical"]:
        gas_level = 3
        gas_status = "FIRE / EXPLOSION HAZARD"
        gas_color = "#ef4444"
    elif gas >= gas_cfg["warning"]:
        gas_level = 2
        gas_status = "GAS LEAK / SMOKE WARNING"
        gas_color = "#f97316"
    elif gas >= gas_cfg["advisory"]:
        gas_level = 1
        gas_status = "ELEVATED GAS DETECTED"
        gas_color = "#eab308"
    else:
        gas_level = 0
        gas_status = "CLEAN AIR / NORMAL"
        gas_color = "#10b981"

    # 4. Composite Severity Level
    hazard_levels = [eq_level, fl_level, gas_level]
    overall_level = max(hazard_levels)

    # Multi-hazard compound rule: two or more level 1 hazards elevate to level 2
    if hazard_levels.count(1) >= 2 and overall_level == 1:
        overall_level = 2
    # Two or more level 2 hazards elevate to level 3
    if hazard_levels.count(2) >= 2 and overall_level == 2:
        overall_level = 3

    # Primary hazard determination
    active_hazards = []
    if eq_level > 0:
        active_hazards.append(f"Earthquake (Lvl {eq_level})")
    if fl_level > 0:
        active_hazards.append(f"Flood (Lvl {fl_level})")
    if gas_level > 0:
        active_hazards.append(f"Fire/Gas (Lvl {gas_level})")

    primary_hazard = ", ".join(active_hazards) if active_hazards else "None"

    # Status labels, colors, and emergency SOP guidance
    guidance = []
    if overall_level == 3:
        overall_status = "CRITICAL EMERGENCY"
        overall_color = "#b91c1c"
        alert_sound = True
        if eq_level == 3:
            guidance.append("SEISMIC EMERGENCY: Severe ground motion detected. Drop, Cover, and Hold On.")
            guidance.append("Stay clear of glass, unanchored structures, and power fixtures.")
        if fl_level == 3:
            guidance.append("FLOOD WARNING: Critical water ingress detected. Move to elevated ground immediately.")
            guidance.append("Do not enter or traverse moving water.")
        if gas_level == 3:
            guidance.append("HAZARDOUS ATMOSPHERE: High combustible gas or smoke density. Evacuate structure.")
            guidance.append("Do not operate electrical switches or open flames. Ventilate exit pathways.")
    elif overall_level == 2:
        overall_status = "WARNING - ELEVATED RISK"
        overall_color = "#c2410c"
        alert_sound = True
        if eq_level >= 2:
            guidance.append("Moderate seismic activity detected. Inspect structural surroundings and secure loose items.")
        if fl_level >= 2:
            guidance.append("Water accumulation detected. Move equipment off ground level and check drainage.")
        if gas_level >= 2:
            guidance.append("Elevated combustible gas or smoke reading. Shut off gas supply and verify ventilation.")
    elif overall_level == 1:
        overall_status = "ADVISORY - ABNORMAL READING"
        overall_color = "#a16207"
        alert_sound = False
        guidance.append("Minor parameter anomaly registered. Heightened sensor sampling active.")
        if eq_level == 1:
            guidance.append("Low-magnitude vibration detected. Monitoring for secondary tremors.")
        if fl_level == 1:
            guidance.append("Moisture contact detected on primary water sensor probe.")
        if gas_level == 1:
            guidance.append("Trace gas or ambient smoke concentration above baseline.")
    else:
        overall_status = "NORMAL - ALL SYSTEMS NOMINAL"
        overall_color = "#15803d"
        alert_sound = False
        guidance.append("All structural, hydrologic, and atmospheric parameters within normal baseline limits.")
        guidance.append("Continuous monitoring active.")

    return {
        "overall_level": overall_level,
        "overall_status": overall_status,
        "overall_color": overall_color,
        "primary_hazard": primary_hazard,
        "earthquake": {
            "level": eq_level,
            "status": eq_status,
            "magnitude": eq_mag,
            "gyro_mag": gyro_mag,
            "color": eq_color
        },
        "flood": {
            "level": fl_level,
            "status": fl_status,
            "level_value": water,
            "percentage": water_pct,
            "color": fl_color
        },
        "fire_gas": {
            "level": gas_level,
            "status": gas_status,
            "gas_value": gas,
            "percentage": gas_pct,
            "color": gas_color
        },
        "guidance": guidance,
        "alert_sound": alert_sound
    }

def update_system_state(telemetry):
    """Thread-safe update of current telemetry, severity index, historical buffer, and alerts."""
    global current_telemetry, current_severity, last_logged_severity, alert_counter

    severity = calculate_severity(telemetry)

    with state_lock:
        current_telemetry = telemetry
        current_severity = severity

        # Update historical ring buffer
        t_str = telemetry["formatted_time"]
        history_data["timestamps"].append(t_str)
        history_data["eq_magnitude"].append(severity["earthquake"]["magnitude"])
        history_data["water_level"].append(telemetry["water"])
        history_data["gas_level"].append(telemetry["gas"])

        # Alert logging condition: escalation or level >= 2
        lvl = severity["overall_level"]
        if lvl > 0 and (lvl != last_logged_severity or lvl >= 2):
            alert_counter += 1
            alert_entry = {
                "id": alert_counter,
                "timestamp": t_str,
                "level": lvl,
                "status": severity["overall_status"],
                "hazard": severity["primary_hazard"],
                "color": severity["overall_color"],
                "details": f"Vib: {severity['earthquake']['magnitude']} | Water: {telemetry['water']} | Gas: {telemetry['gas']}"
            }
            alert_log.appendleft(alert_entry)
            last_logged_severity = lvl
        elif lvl == 0 and last_logged_severity > 0:
            alert_entry = {
                "timestamp": t_str,
                "level": 0,
                "status": "NORMAL / ALL CLEAR",
                "hazard": "All Clear",
                "color": "#10b981",
                "details": "Conditions normalized back within safe operating ranges."
            }
            alert_log.appendleft(alert_entry)
            last_logged_severity = 0

# ==========================================
# SERIAL DATA PARSER & THREAD
# ==========================================
def parse_sketch_stream(serial_conn):
    """
    Reads lines from the Arduino serial port (matching sketch_nov15a.ino)
    Parses acceleration, gyroscope, water, and gas readings.
    """
    frame = {
        "mpu_connected": True,
        "ax": 0, "ay": 0, "az": 0,
        "gx": 0, "gy": 0, "gz": 0,
        "water": 0,
        "gas": 0
    }
    in_frame = False

    re_acc = re.compile(r"MPU Acceleration:\s*(-?\d+)\s*\|\s*(-?\d+)\s*\|\s*(-?\d+)")
    re_gyro = re.compile(r"MPU Gyroscope:\s*(-?\d+)\s*\|\s*(-?\d+)\s*\|\s*(-?\d+)")
    re_water = re.compile(r"Water Level:\s*(\d+)")
    re_gas = re.compile(r"MQ-2 Gas/Smoke:\s*(\d+)")

    while not stop_threads.is_set():
        try:
            line_bytes = serial_conn.readline()
            if not line_bytes:
                continue

            line = line_bytes.decode('utf-8', errors='ignore').strip()
            if not line:
                continue

            if "========== SENSOR DATA ==========" in line:
                in_frame = True
                frame = {
                    "mpu_connected": True,
                    "ax": 0, "ay": 0, "az": 0,
                    "gx": 0, "gy": 0, "gz": 0,
                    "water": 0,
                    "gas": 0
                }
                continue

            if in_frame:
                m_acc = re_acc.search(line)
                if m_acc:
                    frame["ax"] = int(m_acc.group(1))
                    frame["ay"] = int(m_acc.group(2))
                    frame["az"] = int(m_acc.group(3))
                    continue

                m_gyro = re_gyro.search(line)
                if m_gyro:
                    frame["gx"] = int(m_gyro.group(1))
                    frame["gy"] = int(m_gyro.group(2))
                    frame["gz"] = int(m_gyro.group(3))
                    continue

                if "MPU: Disconnected" in line:
                    frame["mpu_connected"] = False
                    continue

                m_water = re_water.search(line)
                if m_water:
                    frame["water"] = int(m_water.group(1))
                    continue

                m_gas = re_gas.search(line)
                if m_gas:
                    frame["gas"] = int(m_gas.group(1))
                    continue

                if "=================================" in line:
                    frame["timestamp"] = time.time()
                    frame["formatted_time"] = datetime.now().strftime("%H:%M:%S")
                    update_system_state(frame)
                    in_frame = False

        except serial.SerialException as e:
            serial_state["connected"] = False
            serial_state["last_error"] = str(e)
            break
        except Exception as e:
            time.sleep(0.05)

def serial_worker(port, baudrate):
    """Background thread managing the serial connection life cycle."""
    global serial_instance
    try:
        serial_instance = serial.Serial(port, baudrate, timeout=1.0)
        time.sleep(1.8)  # Arduino auto-reset settling time
        serial_state["connected"] = True
        serial_state["port"] = port
        serial_state["baudrate"] = baudrate
        serial_state["mode"] = "serial"
        serial_state["last_error"] = None

        parse_sketch_stream(serial_instance)
    except Exception as e:
        serial_state["connected"] = False
        serial_state["last_error"] = str(e)
        print(f"[NETRA X] Serial connection error: {e}. Switching to simulation demo mode...")
        start_simulation("normal")
    finally:
        if serial_instance and serial_instance.is_open:
            try:
                serial_instance.close()
            except Exception:
                pass
        if serial_state["mode"] == "serial":
            serial_state["connected"] = False
            serial_state["mode"] = "disconnected"

# ==========================================
# SIMULATION WORKER (DEMO & TEST MODE)
# ==========================================
def start_simulation(scenario="normal"):
    """Starts or switches the system to simulation mode."""
    global simulation_thread
    serial_state["connected"] = True
    serial_state["mode"] = "simulation"
    serial_state["port"] = "SIMULATOR-VIRTUAL"
    serial_state["simulation_scenario"] = scenario
    stop_threads.clear()
    if simulation_thread is None or not simulation_thread.is_alive():
        simulation_thread = threading.Thread(target=simulation_worker, daemon=True)
        simulation_thread.start()

def simulation_worker():
    """Generates realistic sensor streams to test all severity levels without physical hardware."""
    import random
    step = 0

    while not stop_threads.is_set():
        if serial_state["mode"] != "simulation":
            time.sleep(0.5)
            continue

        scenario = serial_state.get("simulation_scenario", "normal")
        step += 1

        ax, ay, az = 0, 0, 0
        gx, gy, gz = 0, 0, 0
        water = random.randint(15, 60)
        gas = random.randint(110, 190)

        # Baseline jitter
        ax = random.randint(-40, 40)
        ay = random.randint(-40, 40)
        az = random.randint(-50, 50)

        if scenario == "earthquake":
            # Violent seismic tremors
            ax = random.randint(-3500, 3500)
            ay = random.randint(-3500, 3500)
            az = random.randint(-2000, 2000)
            gx = random.randint(-450, 450)
            gy = random.randint(-450, 450)
            gz = random.randint(-450, 450)
        elif scenario == "flood":
            # Rising water inundation
            water = min(920, int(350 + 450 * math.sin(step * 0.15) + random.randint(0, 80)))
        elif scenario == "fire_gas":
            # Thick smoke and combustible gas
            gas = min(880, int(420 + 400 * math.sin(step * 0.15) + random.randint(0, 60)))
        elif scenario == "multi_hazard":
            # Combined disaster event
            ax = random.randint(-4200, 4200)
            ay = random.randint(-4200, 4200)
            water = random.randint(620, 850)
            gas = random.randint(580, 820)

        sim_telemetry = {
            "timestamp": time.time(),
            "formatted_time": datetime.now().strftime("%H:%M:%S"),
            "mpu_connected": True,
            "ax": ax, "ay": ay, "az": az,
            "gx": gx, "gy": gy, "gz": gz,
            "water": water,
            "gas": gas
        }

        update_system_state(sim_telemetry)
        time.sleep(0.48)

# ==========================================
# FLASK WEB ROUTES & APIS
# ==========================================
@app.route("/")
def index():
    return render_template("index.html")

@app.route("/api/health")
def api_health():
    """Lightweight health check endpoint for Android client connectivity checks."""
    return jsonify({
        "status": "ok",
        "timestamp": time.time(),
        "mode": serial_state["mode"]
    })

@app.route("/api/alert/status")
def api_alert_status():
    """Returns compact real-time alert status snapshot for the Android client."""
    now = time.time()
    with state_lock:
        latest_alert = alert_log[0] if len(alert_log) > 0 else None
        payload = {
            "server_time": now,
            "formatted_time": current_telemetry["formatted_time"],
            "overall_level": current_severity["overall_level"],
            "overall_status": current_severity["overall_status"],
            "primary_hazard": current_severity["primary_hazard"],
            "guidance": list(current_severity["guidance"]),
            "earthquake": dict(current_severity["earthquake"]),
            "flood": dict(current_severity["flood"]),
            "fire_gas": dict(current_severity["fire_gas"]),
            "latest_alert_id": alert_counter,
            "latest_alert": dict(latest_alert) if latest_alert is not None else None,
            "connection_mode": serial_state["mode"],
            "water": current_telemetry["water"],
            "gas": current_telemetry["gas"],
            "eq_magnitude": current_severity["earthquake"]["magnitude"],
        }
    return jsonify(payload)

@app.route("/api/data")
def api_data():
    """Returns real-time telemetry, severity analysis, history and connection state."""
    with state_lock:
        data = {
            "telemetry": current_telemetry,
            "severity": current_severity,
            "history": {
                "timestamps": list(history_data["timestamps"]),
                "eq_magnitude": list(history_data["eq_magnitude"]),
                "water_level": list(history_data["water_level"]),
                "gas_level": list(history_data["gas_level"])
            },
            "alerts": list(alert_log),
            "connection": {
                "connected": serial_state["connected"],
                "port": serial_state["port"],
                "baudrate": serial_state["baudrate"],
                "mode": serial_state["mode"],
                "scenario": serial_state["simulation_scenario"],
                "last_error": serial_state["last_error"]
            }
        }
    return jsonify(data)

@app.route("/api/ports")
def api_ports():
    """Lists all detected COM/serial ports on the system."""
    ports = []
    if SERIAL_AVAILABLE:
        try:
            for p in serial.tools.list_ports.comports():
                ports.append({
                    "device": p.device,
                    "description": p.description,
                    "hwid": p.hwid
                })
        except Exception as e:
            return jsonify({"success": False, "error": str(e), "ports": []})
    return jsonify({"success": True, "ports": ports})

@app.route("/api/connect", methods=["POST"])
def api_connect():
    """Connect to a specified serial port."""
    global serial_thread, stop_threads

    if not SERIAL_AVAILABLE:
        return jsonify({"success": False, "error": "pyserial is not installed."}), 400

    payload = request.get_json() or {}
    port = payload.get("port")
    baud = int(payload.get("baudrate", DEFAULT_BAUD))

    if not port:
        return jsonify({"success": False, "error": "No port specified"}), 400

    # Stop any running threads
    stop_threads.set()
    if serial_thread and serial_thread.is_alive():
        serial_thread.join(timeout=1.0)

    stop_threads.clear()
    serial_state["mode"] = "serial"
    serial_thread = threading.Thread(target=serial_worker, args=(port, baud), daemon=True)
    serial_thread.start()

    time.sleep(0.5)
    return jsonify({
        "success": True,
        "message": f"Connecting to {port} @ {baud} baud...",
        "port": port
    })

@app.route("/api/disconnect", methods=["POST"])
def api_disconnect():
    """Disconnect active serial connection."""
    global serial_instance, stop_threads
    stop_threads.set()
    if serial_instance and serial_instance.is_open:
        try:
            serial_instance.close()
        except Exception:
            pass
    serial_state["connected"] = False
    serial_state["mode"] = "disconnected"
    serial_state["port"] = None
    return jsonify({"success": True, "message": "Serial connection closed."})

@app.route("/api/simulate", methods=["POST"])
def api_simulate():
    """Enables/configures simulation mode."""
    global simulation_thread, stop_threads

    payload = request.get_json() or {}
    enabled = payload.get("enabled", True)
    scenario = payload.get("scenario", "normal")

    if enabled:
        # Disconnect serial if active
        if serial_instance and serial_instance.is_open:
            try:
                serial_instance.close()
            except Exception:
                pass
        start_simulation(scenario)
        return jsonify({"success": True, "mode": "simulation", "scenario": scenario})
    else:
        serial_state["connected"] = False
        serial_state["mode"] = "disconnected"
        serial_state["port"] = None
        return jsonify({"success": True, "mode": "disconnected"})

@app.route("/api/clear_alerts", methods=["POST"])
def api_clear_alerts():
    """Clears alert history."""
    with state_lock:
        alert_log.clear()
    return jsonify({"success": True, "message": "Alert history cleared."})

@app.route("/api/thresholds", methods=["GET", "POST"])
def api_thresholds():
    """View or update severity thresholds."""
    if request.method == "POST":
        payload = request.get_json() or {}
        for cat in ["earthquake", "flood", "fire_gas"]:
            if cat in payload and isinstance(payload[cat], dict):
                THRESHOLDS[cat].update(payload[cat])
        return jsonify({"success": True, "thresholds": THRESHOLDS})
    return jsonify({"success": True, "thresholds": THRESHOLDS})

# ==========================================
# BOOTSTRAP INITIALIZATION
# ==========================================
def auto_start():
    """Attempts to auto-detect and connect to Arduino COM port, or starts simulation mode if none."""
    global serial_thread, simulation_thread

    # Check for available COM ports
    detected_port = None
    if SERIAL_AVAILABLE:
        try:
            ports = serial.tools.list_ports.comports()
            # Prioritize standard USB-Serial / Arduino indicators or first available COM
            for p in ports:
                desc = p.description.lower()
                if "arduino" in desc or "ch340" in desc or "usb serial" in desc or "cp210" in desc:
                    detected_port = p.device
                    break
            if not detected_port and len(ports) > 0:
                detected_port = ports[0].device
        except Exception:
            detected_port = None

    if detected_port:
        print(f"[NETRA X] Detected serial device on {detected_port}. Launching serial reader...")
        serial_thread = threading.Thread(target=serial_worker, args=(detected_port, DEFAULT_BAUD), daemon=True)
        serial_thread.start()
    else:
        print("[NETRA X] No active hardware port found. Launching simulation mode for evaluation...")
        serial_state["connected"] = True
        serial_state["mode"] = "simulation"
        serial_state["port"] = "SIMULATOR-VIRTUAL"
        simulation_thread = threading.Thread(target=simulation_worker, daemon=True)
        simulation_thread.start()

if __name__ == "__main__":
    auto_start()
    print("=============================================================")
    print(" NETRA X - Disaster Management & Severity Monitoring Engine")
    print(" Web Dashboard: http://127.0.0.1:5000")
    print("=============================================================")
    app.run(host="0.0.0.0", port=5000, debug=False, threaded=True)
