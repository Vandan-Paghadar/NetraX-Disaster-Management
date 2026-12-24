"""
Unit and integration test for Disaster Management backend and severity engine.
"""
import unittest
import json
from app import app, calculate_severity, update_system_state, serial_state

class TestDisasterManagement(unittest.TestCase):
    def setUp(self):
        self.client = app.test_client()

    def test_severity_normal(self):
        telemetry = {
            "ax": 10, "ay": 10, "az": 16384,
            "gx": 2, "gy": 0, "gz": 1,
            "water": 40,
            "gas": 120,
            "mpu_connected": True
        }
        res = calculate_severity(telemetry)
        self.assertEqual(res["overall_level"], 0)
        self.assertIn("NORMAL", res["overall_status"])

    def test_severity_earthquake_critical(self):
        telemetry = {
            "ax": 4600, "ay": 1200, "az": 16384,
            "gx": 10, "gy": 5, "gz": 0,
            "water": 50,
            "gas": 130,
            "mpu_connected": True
        }
        res = calculate_severity(telemetry)
        self.assertEqual(res["earthquake"]["level"], 3)
        self.assertEqual(res["overall_level"], 3)
        self.assertTrue(res["alert_sound"])

    def test_severity_flood_warning(self):
        telemetry = {
            "ax": 0, "ay": 0, "az": 16384,
            "gx": 0, "gy": 0, "gz": 0,
            "water": 450,
            "gas": 150,
            "mpu_connected": True
        }
        res = calculate_severity(telemetry)
        self.assertEqual(res["flood"]["level"], 2)
        self.assertEqual(res["overall_level"], 2)

    def test_severity_fire_critical(self):
        telemetry = {
            "ax": 0, "ay": 0, "az": 16384,
            "gx": 0, "gy": 0, "gz": 0,
            "water": 50,
            "gas": 750,
            "mpu_connected": True
        }
        res = calculate_severity(telemetry)
        self.assertEqual(res["fire_gas"]["level"], 3)
        self.assertEqual(res["overall_level"], 3)

    def test_multi_hazard_escalation(self):
        # Two level-1 hazards escalate overall level to 2
        telemetry = {
            "ax": 850, "ay": 0, "az": 16384,  # Eq level 1
            "gx": 0, "gy": 0, "gz": 0,
            "water": 200,                      # Flood level 1
            "gas": 150,
            "mpu_connected": True
        }
        res = calculate_severity(telemetry)
        self.assertEqual(res["overall_level"], 2)

    def test_flask_index(self):
        resp = self.client.get("/")
        self.assertIn(b"Disaster Monitoring", resp.data)

    def test_flask_api_data(self):
        resp = self.client.get("/api/data")
        self.assertEqual(resp.status_code, 200)
        data = json.loads(resp.data)
        self.assertIn("telemetry", data)
        self.assertIn("severity", data)
        self.assertIn("history", data)
        self.assertIn("connection", data)

    def test_flask_api_ports(self):
        resp = self.client.get("/api/ports")
        self.assertEqual(resp.status_code, 200)
        data = json.loads(resp.data)
        self.assertTrue(data["success"])
        self.assertIsInstance(data["ports"], list)

    def test_flask_api_simulation(self):
        resp = self.client.post("/api/simulate", json={"enabled": True, "scenario": "earthquake"})
        self.assertEqual(resp.status_code, 200)
        data = json.loads(resp.data)
        self.assertEqual(data["mode"], "simulation")
        self.assertEqual(data["scenario"], "earthquake")

    def test_flask_api_health(self):
        resp = self.client.get("/api/health")
        self.assertEqual(resp.status_code, 200)
        data = json.loads(resp.data)
        self.assertEqual(data["status"], "ok")
        self.assertIsInstance(data["timestamp"], float)
        self.assertEqual(data["mode"], serial_state["mode"])

    def test_flask_api_alert_status_schema(self):
        resp = self.client.get("/api/alert/status")
        self.assertEqual(resp.status_code, 200)
        data = json.loads(resp.data)
        expected_keys = {
            "server_time",
            "formatted_time",
            "overall_level",
            "overall_status",
            "primary_hazard",
            "guidance",
            "earthquake",
            "flood",
            "fire_gas",
            "latest_alert_id",
            "latest_alert",
            "connection_mode",
            "water",
            "gas",
            "eq_magnitude",
        }
        self.assertTrue(expected_keys.issubset(data.keys()))
        self.assertIsInstance(data["server_time"], float)
        self.assertIsInstance(data["formatted_time"], str)
        self.assertIsInstance(data["overall_level"], int)
        self.assertIsInstance(data["overall_status"], str)
        self.assertIsInstance(data["primary_hazard"], str)
        self.assertIsInstance(data["guidance"], list)
        self.assertIsInstance(data["earthquake"], dict)
        self.assertIsInstance(data["flood"], dict)
        self.assertIsInstance(data["fire_gas"], dict)
        self.assertIsInstance(data["latest_alert_id"], int)
        self.assertEqual(data["connection_mode"], serial_state["mode"])
        self.assertIsInstance(data["water"], int)
        self.assertIsInstance(data["gas"], int)
        self.assertIsInstance(data["eq_magnitude"], (int, float))

    def test_monotonic_alert_id(self):
        # Ensure background simulation does not mutate state mid-test
        self.client.post("/api/simulate", json={"enabled": False})
        before = json.loads(self.client.get("/api/alert/status").data)["latest_alert_id"]

        # Normal reading should not increment alert_counter
        update_system_state({
            "timestamp": 1.0,
            "formatted_time": "10:00:00",
            "mpu_connected": True,
            "ax": 0, "ay": 0, "az": 16384,
            "gx": 0, "gy": 0, "gz": 0,
            "water": 10, "gas": 100
        })
        after_normal = json.loads(self.client.get("/api/alert/status").data)
        self.assertEqual(after_normal["latest_alert_id"], before)

        # First warning alert increments counter
        update_system_state({
            "timestamp": 2.0,
            "formatted_time": "10:00:01",
            "mpu_connected": True,
            "ax": 0, "ay": 0, "az": 16384,
            "gx": 0, "gy": 0, "gz": 0,
            "water": 400, "gas": 100
        })
        first = json.loads(self.client.get("/api/alert/status").data)
        self.assertEqual(first["latest_alert_id"], before + 1)
        self.assertIsNotNone(first["latest_alert"])
        self.assertEqual(first["latest_alert"]["id"], first["latest_alert_id"])
        self.assertEqual(first["water"], 400)

        # Second critical alert increments counter monotonically
        update_system_state({
            "timestamp": 3.0,
            "formatted_time": "10:00:02",
            "mpu_connected": True,
            "ax": 5000, "ay": 0, "az": 16384,
            "gx": 0, "gy": 0, "gz": 0,
            "water": 400, "gas": 700
        })
        second = json.loads(self.client.get("/api/alert/status").data)
        self.assertEqual(second["latest_alert_id"], before + 2)
        self.assertEqual(second["latest_alert"]["id"], second["latest_alert_id"])
        self.assertEqual(second["overall_level"], 3)
        self.assertEqual(second["gas"], 700)

if __name__ == "__main__":
    unittest.main()
