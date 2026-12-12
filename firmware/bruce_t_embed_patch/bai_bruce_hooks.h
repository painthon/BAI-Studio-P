#pragma once

#include <Arduino.h>
#include <FastLED.h>

#define BAI_LED_PIN 7
#define BAI_NUM_LEDS 8
#define BAI_ROTARY_KEY_PIN 0

enum BaiLedState {
    BAI_LED_IDLE,
    BAI_LED_THINKING,
    BAI_LED_EXECUTING,
    BAI_LED_TRANSMITTING_RF,
    BAI_LED_APPROVAL_REQUIRED,
    BAI_LED_ERROR
};

class BaiBruceHooks {
public:
    static void init();
    static void update();
    static void setLedState(BaiLedState state);
    static bool isApprovalPending();
    static void promptApproval(const String& action, const String& details);
    static void handleCommand(const String& rawCommand);

private:
    static CRGB leds[BAI_NUM_LEDS];
    static BaiLedState currentState;
    static bool approvalPending;
    static String pendingAction;
    static String pendingDetails;
    static unsigned long lastUpdate;
    static unsigned long lastButtonTriggerMs;
    static uint8_t animStep;

    static void updateLeds();
    static void sendResponse(const String& response);
};
