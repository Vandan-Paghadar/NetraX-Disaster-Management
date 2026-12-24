#include <Wire.h>

uint8_t mpu_addr = 0x68;
#define WATER_PIN A0
#define MQ2_PIN A1


long ax_offset = 0, ay_offset = 0, az_offset = 0;
long gx_offset = 0, gy_offset = 0, gz_offset = 0;
bool mpu_ready = false;

int16_t readMPU(byte reg, bool &ok) {
  Wire.beginTransmission(mpu_addr);
  Wire.write(reg);
  if (Wire.endTransmission(false) != 0) {
    ok = false;
    return 0;
  }

  uint8_t n = Wire.requestFrom((uint8_t)mpu_addr, (uint8_t)2, (uint8_t)true);
  if (n < 2) {
    ok = false;
    return 0;
  }

  ok = true;
  return (int16_t)((Wire.read() << 8) | Wire.read());
}

int16_t applyDeadzone(int16_t val, int16_t threshold) {
  if (abs(val) < threshold) return 0;
  return val;
}

bool initMPU() {
  uint8_t addrs[] = {0x68, 0x69};
  for (uint8_t i = 0; i < 2; i++) {
    Wire.beginTransmission(addrs[i]);
    Wire.write(0x6B); // PWR_MGMT_1
    Wire.write(0x00); // Wake up
    if (Wire.endTransmission(true) == 0) {
      mpu_addr = addrs[i];

      // Gyro 10Hz DLPF (works across MPU6050 & MPU6500 clones)
      Wire.beginTransmission(mpu_addr);
      Wire.write(0x1A);
      Wire.write(0x05);
      Wire.endTransmission(true);

      // Accel 10Hz DLPF (for 0x70 MPU6500 variants)
      Wire.beginTransmission(mpu_addr);
      Wire.write(0x1D);
      Wire.write(0x05);
      Wire.endTransmission(true);

      return true;
    }
  }
  return false;
}

void calibrateMPU() {
  Serial.println("Calibrating MPU... Keep flat and still!");
  const int samples = 300;
  int valid = 0;

  for (int i = 0; i < samples; i++) {
    bool ok;
    int16_t rx = readMPU(0x3B, ok);
    if (ok) {
      ax_offset += rx;
      ay_offset += readMPU(0x3D, ok);
      az_offset += readMPU(0x3F, ok);
      gx_offset += readMPU(0x43, ok);
      gy_offset += readMPU(0x45, ok);
      gz_offset += readMPU(0x47, ok);
      valid++;
    }
    delay(2);
  }

  if (valid > 0) {
    ax_offset /= valid;
    ay_offset /= valid;
    az_offset = (az_offset / valid) - 16384;
    gx_offset /= valid;
    gy_offset /= valid;
    gz_offset /= valid;
    Serial.print("Calibration Complete! (Samples: ");
    Serial.print(valid);
    Serial.println(")");
  } else {
    Serial.println("Calibration Failed: MPU not responding.");
  }
}

void setup() {
  Serial.begin(115200);
  Serial.println("\n================================");
  Serial.println(" NETRA X - SENSOR TEST SYSTEM");
  Serial.println("================================");

  Wire.begin();
  Wire.setWireTimeout(3000, true);
  delay(300);

  mpu_ready = initMPU();
  if (mpu_ready) {
    Serial.print("MPU detected at 0x");
    Serial.println(mpu_addr, HEX);
    delay(200);
    calibrateMPU();
  } else {
    Serial.println("MPU not detected (check A4=SDA, A5=SCL, 5V, GND).");
  }
}

void loop() {
  bool ok = false;
  long sum_ax = 0, sum_ay = 0, sum_az = 0;
  long sum_gx = 0, sum_gy = 0, sum_gz = 0;
  int valid = 0;

  for (int i = 0; i < 10; i++) {
    int16_t rx = readMPU(0x3B, ok);
    if (ok) {
      sum_ax += (rx - ax_offset);
      sum_ay += (readMPU(0x3D, ok) - ay_offset);
      sum_az += (readMPU(0x3F, ok) - az_offset);
      sum_gx += (readMPU(0x43, ok) - gx_offset);
      sum_gy += (readMPU(0x45, ok) - gy_offset);
      sum_gz += (readMPU(0x47, ok) - gz_offset);
      valid++;
    }
    delay(2);
  }

  int water = analogRead(WATER_PIN);
  int gas = analogRead(MQ2_PIN);

  Serial.println("\n========== SENSOR DATA ==========");

  if (valid > 0) {
    Serial.print("MPU Acceleration: ");
    Serial.print(applyDeadzone(sum_ax / valid, 200));
    Serial.print(" | ");
    Serial.print(applyDeadzone(sum_ay / valid, 200));
    Serial.print(" | ");
    Serial.println(sum_az / valid);

    Serial.print("MPU Gyroscope: ");
    Serial.print(applyDeadzone(sum_gx / valid, 25));
    Serial.print(" | ");
    Serial.print(applyDeadzone(sum_gy / valid, 25));
    Serial.print(" | ");
    Serial.println(applyDeadzone(sum_gz / valid, 25));
  } else {
    Serial.println("MPU: Disconnected");
    mpu_ready = initMPU();
  }

  Serial.print("Water Level: ");
  Serial.println(water);

  Serial.print("MQ-2 Gas/Smoke: ");
  Serial.println(gas);

  Serial.println("=================================");
  delay(480);
}
