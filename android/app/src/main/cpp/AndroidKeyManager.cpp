#include "AndroidKeyManager.h"

AndroidKeyManager::AndroidKeyManager() {
    ResetKeyState();
}

bool AndroidKeyManager::IsKeyPressed(uint16_t keyCode) {
    if (_disabled.load(std::memory_order_relaxed)) {
        return false;
    }
    if (keyCode == 0 || keyCode >= kMaxScanCodes) {
        return false;
    }
    return _keyStates[keyCode].load(std::memory_order_relaxed);
}

vector<uint16_t> AndroidKeyManager::GetPressedKeys() {
    vector<uint16_t> pressed;
    if (_disabled.load(std::memory_order_relaxed)) {
        return pressed;
    }
    for (uint16_t code = 1; code < kMaxScanCodes; ++code) {
        if (_keyStates[code].load(std::memory_order_relaxed)) {
            pressed.push_back(code);
        }
    }
    return pressed;
}

string AndroidKeyManager::GetKeyName(uint16_t keyCode) {
    return "Key" + std::to_string(keyCode);
}

uint16_t AndroidKeyManager::GetKeyCode(string /*keyName*/) {
    return 0;
}

bool AndroidKeyManager::SetKeyState(uint16_t scanCode, bool state) {
    if (scanCode == 0 || scanCode >= kMaxScanCodes) {
        return false;
    }
    _keyStates[scanCode].store(state, std::memory_order_relaxed);
    return true;
}

void AndroidKeyManager::ResetKeyState() {
    for (auto& state : _keyStates) {
        state.store(false, std::memory_order_relaxed);
    }
}

void AndroidKeyManager::SetDisabled(bool disabled) {
    _disabled.store(disabled, std::memory_order_relaxed);
}
