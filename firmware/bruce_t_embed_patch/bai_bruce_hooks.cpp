#include "bai_bruce_hooks.h"

CRGB BaiBruceHooks::leds[BAI_NUM_LEDS];
BaiLedState BaiBruceHooks::currentState = BAI_LED_IDLE;
bool BaiBruceHooks::approvalPending = false;
String BaiBruceHooks::pendingAction = "";
String BaiBruceHooks::pendingDetails = "";
unsigned long BaiBruceHooks::lastUpdate = 0;
unsigned long BaiBruceHooks::lastButtonTriggerMs = 0;
uint8_t BaiBruceHooks::animStep = 0;

void BaiBruceHooks::init() {
    FastLED.addLeds<WS2812, BAI_LED_PIN, GRB>(leds, BAI_NUM_LEDS);
    FastLED.setBrightness(64);
    pinMode(BAI_ROTARY_KEY_PIN, INPUT_PULLUP);
    setLedState(BAI_LED_IDLE);
}

void BaiBruceHooks::setLedState(BaiLedState state) {
    currentState = state;
    animStep = 0;
}

bool BaiBruceHooks::isApprovalPending() {
    return approvalPending;
}

void BaiBruceHooks::promptApproval(const String& action, const String& details) {
    approvalPending = true;
    pendingAction = action;
    pendingDetails = details;
    setLedState(BAI_LED_APPROVAL_REQUIRED);

    Serial.printf("[BAI:PROMPT] %s %s\n", action.c_str(), details.c_str());
}

void BaiBruceHooks::handleCommand(const String& rawCommand) {
    String cmd = rawCommand;
    cmd.trim();

    if (cmd.startsWith("bai:prompt_approval") || cmd.startsWith("bai-studio:prompt_approval")) {
        int firstSpace = cmd.indexOf(' ');
        int secondSpace = cmd.indexOf(' ', firstSpace + 1);
        String action = (firstSpace != -1) ? cmd.substring(firstSpace + 1, (secondSpace != -1) ? secondSpace : cmd.length()) : "ACTION";
        String details = (secondSpace != -1) ? cmd.substring(secondSpace + 1) : "";
        promptApproval(action, details);
    } else if (cmd.startsWith("bai:led") || cmd.startsWith("bai-studio:led")) {
        // Format: bai:led <state_name>
        if (cmd.indexOf("thinking") != -1) setLedState(BAI_LED_THINKING);
        else if (cmd.indexOf("executing") != -1) setLedState(BAI_LED_EXECUTING);
        else if (cmd.indexOf("tx") != -1) setLedState(BAI_LED_TRANSMITTING_RF);
        else if (cmd.indexOf("error") != -1) setLedState(BAI_LED_ERROR);
        else setLedState(BAI_LED_IDLE);
        sendResponse("[BAI:OK:0]");
    }
}

void BaiBruceHooks::update() {
    unsigned long now = millis();
    if (now - lastUpdate >= 40) { // ~25 FPS animation loop
        lastUpdate = now;
        updateLeds();

        // Check hardware rotary center click when approval is pending (non-blocking debounce)
        if (approvalPending && (now - lastButtonTriggerMs >= 250)) {
            if (digitalRead(BAI_ROTARY_KEY_PIN) == LOW) {
                lastButtonTriggerMs = now;
                approvalPending = false;
                setLedState(BAI_LED_EXECUTING);
                sendResponse("[BAI:APPROVED]");
                sendResponse("[BAI:EVT:BTN_APPROVED]");
            }
        }
    }
}

void BaiBruceHooks::updateLeds() {
    animStep++;

    switch (currentState) {
        case BAI_LED_IDLE: {
            // Subtle breathing dark blue
            uint8_t breath = sin8(animStep * 2);
            CRGB color = CRGB(0, 0, breath / 4);
            fill_solid(leds, BAI_NUM_LEDS, color);
            break;
        }
        case BAI_LED_THINKING: {
            // Rotating cyan chase
            fadeToBlackBy(leds, BAI_NUM_LEDS, 60);
            int head = (animStep / 2) % BAI_NUM_LEDS;
            leds[head] = CRGB::Cyan;
            break;
        }
        case BAI_LED_EXECUTING: {
            // Green pulse
            uint8_t pulse = sin8(animStep * 4);
            fill_solid(leds, BAI_NUM_LEDS, CRGB(0, pulse, 0));
            break;
        }
        case BAI_LED_TRANSMITTING_RF: {
            // Fast purple/violet strobe for Sub-GHz external antenna activity
            CRGB color = (animStep % 4 < 2) ? CRGB(180, 0, 255) : CRGB::Black;
            fill_solid(leds, BAI_NUM_LEDS, color);
            break;
        }
        case BAI_LED_APPROVAL_REQUIRED: {
            // Urgent amber pulse
            uint8_t pulse = sin8(animStep * 6);
            fill_solid(leds, BAI_NUM_LEDS, CRGB(pulse, pulse / 2, 0));
            break;
        }
        case BAI_LED_ERROR: {
            // Double red blink
            CRGB color = (animStep % 16 < 4) ? CRGB::Red : CRGB::Black;
            fill_solid(leds, BAI_NUM_LEDS, color);
            break;
        }
    }
    FastLED.show();
}

void BaiBruceHooks::sendResponse(const String& response) {
    Serial.println(response);
}
