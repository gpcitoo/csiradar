#include <WiFi.h>
#include <WiFiUdp.h>
#include "esp_wifi.h"
#include <Adafruit_NeoPixel.h>
#include <math.h>

const char* WIFI_SSID = "ESP32Router";
const char* WIFI_PASS = "1234567890";

// Cambia a "node_1" en la primera placa y a "node_2" en la segunda placa ESP32-S3
const char* NODE_ID = "node_1";

// IP local del teléfono Android en la misma red Wi-Fi y puerto UDP
const char* ANDROID_IP = "192.168.1.150";
const uint16_t ANDROID_PORT = 4210;
const uint16_t GATEWAY_PING_PORT = 4211;

// LED RGB integrado en ESP32-S3 (habitualmente GPIO 48; cambia a 38 si tu placa lo usa ahí)
#define RGB_LED_PIN 48
#define NUM_PIXELS  1
Adafruit_NeoPixel rgbLed(NUM_PIXELS, RGB_LED_PIN, NEO_GRB + NEO_KHZ800);

WiFiUDP udp;

static volatile float g_intensity = 0.0f;
static volatile uint32_t g_csi_packets = 0;

// Ventana corta y calibración rápida para menor latencia
static float g_base_amp = -1.0f;
static float g_noise_floor = 0.015f;
static float g_win_energy_sum = 0.0f;
static uint32_t g_win_count = 0;
static const uint32_t WIN_SIZE = 2;

static uint32_t g_calib_windows = 0;
static float g_calib_energy_sum = 0.0f;
static const uint32_t CALIB_WINDOWS = 6;

void updateLedFromIntensity(float val) {
    float t = val;
    if (t < 0.0f) t = 0.0f;
    if (t > 1.0f) t = 1.0f;

    uint8_t r = 255;
    uint8_t gb = (uint8_t)roundf(255.0f * (1.0f - t));
    uint8_t brightness = (uint8_t)roundf(35.0f + t * 145.0f);

    rgbLed.setBrightness(brightness);
    rgbLed.setPixelColor(0, rgbLed.Color(r, gb, gb));
    rgbLed.show();
}

void IRAM_ATTR onCsiReceived(void *ctx, wifi_csi_info_t *info) {
    if (!info || !info->buf || info->len <= 0) return;

    int n = info->len / 2;
    if (n <= 0) return;

    float sumAmp = 0.0f;
    for (int i = 0; i < n; i++) {
        float im = (float)info->buf[2 * i];
        float re = (float)info->buf[2 * i + 1];
        sumAmp += sqrtf(re * re + im * im);
    }

    float meanAmp = sumAmp / n;
    g_csi_packets++;

    if (g_base_amp < 0.0f) {
        g_base_amp = meanAmp;
        return;
    }

    float relDev = fabsf(meanAmp - g_base_amp) / (g_base_amp + 0.001f);

    float baseAlpha = (relDev < 0.05f) ? 0.02f : 0.004f;
    g_base_amp = (1.0f - baseAlpha) * g_base_amp + baseAlpha * meanAmp;

    g_win_energy_sum += relDev;
    g_win_count++;

    if (g_win_count < WIN_SIZE) return;

    float winAvgDev = g_win_energy_sum / (float)g_win_count;
    g_win_energy_sum = 0.0f;
    g_win_count = 0;

    if (g_calib_windows < CALIB_WINDOWS) {
        g_calib_energy_sum += winAvgDev;
        g_calib_windows++;
        if (g_calib_windows == CALIB_WINDOWS) {
            float avgCalib = g_calib_energy_sum / (float)CALIB_WINDOWS;
            g_noise_floor = avgCalib;
            if (g_noise_floor < 0.005f) g_noise_floor = 0.005f;
            if (g_noise_floor > 0.12f)  g_noise_floor = 0.12f;
        }
        g_intensity = 0.0f;
        return;
    }

    if (winAvgDev < g_noise_floor * 1.08f + 0.002f) {
        g_noise_floor = 0.97f * g_noise_floor + 0.03f * winAvgDev;
        if (g_noise_floor < 0.005f) g_noise_floor = 0.005f;
        if (g_noise_floor > 0.12f)  g_noise_floor = 0.12f;
    }

    float threshold = g_noise_floor * 1.10f + 0.003f;
    float excess = winAvgDev - threshold;
    float target = 0.0f;

    if (excess > 0.0f) {
        target = excess / 0.015f;
        if (target > 1.0f) target = 1.0f;
    }

    float alpha = (target > g_intensity) ? 0.90f : 0.35f;
    g_intensity = (1.0f - alpha) * g_intensity + alpha * target;
}

void enableCsi() {
    wifi_csi_config_t cfg = {};
    cfg.lltf_en = true;
    cfg.htltf_en = true;
    cfg.stbc_htltf2_en = true;
    cfg.ltf_merge_en = true;
    cfg.channel_filter_en = false;
    cfg.manu_scale = false;
    cfg.shift = 0;
    cfg.dump_ack_en = false;

    esp_err_t err_cfg = esp_wifi_set_csi_config(&cfg);
    esp_err_t err_en  = esp_wifi_set_csi(true);
    esp_err_t err_cb  = esp_wifi_set_csi_rx_cb(onCsiReceived, NULL);

    Serial.printf("CSI init -> cfg:%d en:%d cb:%d\n", err_cfg, err_en, err_cb);
}

void connectWiFi() {
    WiFi.mode(WIFI_STA);
    WiFi.setSleep(false);
    WiFi.begin(WIFI_SSID, WIFI_PASS);

    Serial.print("Conectando a Wi-Fi");
    while (WiFi.status() != WL_CONNECTED) {
        delay(300);
        Serial.print(".");
    }
    Serial.printf("\nConectado. IP ESP32-S3: %s | Gateway: %s\n",
                  WiFi.localIP().toString().c_str(),
                  WiFi.gatewayIP().toString().c_str());
}

void setup() {
    Serial.begin(115200);
    delay(1200);

    rgbLed.begin();
    updateLedFromIntensity(0.0f);

    connectWiFi();
    enableCsi();
}

void loop() {
    if (WiFi.status() != WL_CONNECTED) {
        delay(500);
        WiFi.reconnect();
        return;
    }

    static uint32_t lastSend = 0;
    static uint32_t lastKick = 0;
    static float lastLedVal = -1.0f;

    uint32_t now = millis();

    if (now - lastKick >= 70) {
        lastKick = now;
        IPAddress gw = WiFi.gatewayIP();
        if (gw != INADDR_NONE) {
            udp.beginPacket(gw, GATEWAY_PING_PORT);
            udp.print("csi_kick");
            udp.endPacket();
        }
    }

    if (now - lastSend >= 25) {
        lastSend = now;

        float currentIntensity = g_intensity;
        uint32_t pkts = g_csi_packets;

        if (fabsf(currentIntensity - lastLedVal) >= 0.04f) {
            lastLedVal = currentIntensity;
            updateLedFromIntensity(currentIntensity);
        }

        char payload[128];
        snprintf(payload, sizeof(payload),
                 "{\"id\":\"%s\",\"intensity\":%.2f,\"pkts\":%lu}",
                 NODE_ID, currentIntensity, (unsigned long)pkts);

        udp.beginPacket(ANDROID_IP, ANDROID_PORT);
        udp.print(payload);
        udp.endPacket();

        Serial.println(payload);
    }
}