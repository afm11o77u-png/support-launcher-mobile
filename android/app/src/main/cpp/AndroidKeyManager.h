#pragma once

#include <array>
#include <atomic>
#include <cstdint>
#include "Core/Shared/Interfaces/IKeyManager.h"

class AndroidKeyManager : public IKeyManager {
public:
    enum ButtonIndex : int {
        BTN_A = 0,
        BTN_B = 1,
        BTN_SELECT = 2,
        BTN_START = 3,
        BTN_UP = 4,
        BTN_DOWN = 5,
        BTN_LEFT = 6,
        BTN_RIGHT = 7,
        BTN_COUNT = 8
    };

    static constexpr int kMaxPorts = 4;
    static constexpr size_t kMaxScanCodes = 65;

    static constexpr uint16_t EncodeScanCode(int port, int buttonIndex) {
        if (port < 0 || port >= kMaxPorts || buttonIndex < 0 || buttonIndex >= BTN_COUNT) {
            return 0;
        }
        return static_cast<uint16_t>(1 + port * BTN_COUNT + buttonIndex);
    }

private:
    std::array<std::atomic<bool>, kMaxScanCodes> _keyStates{};
    std::atomic<bool> _disabled{false};

public:
    AndroidKeyManager();
    ~AndroidKeyManager() override = default;

    void RefreshState() override {}
    void UpdateDevices() override {}
    bool IsMouseButtonPressed(MouseButton /*button*/) override { return false; }
    bool IsKeyPressed(uint16_t keyCode) override;
    vector<uint16_t> GetPressedKeys() override;
    string GetKeyName(uint16_t keyCode) override;
    uint16_t GetKeyCode(string keyName) override;

    bool SetKeyState(uint16_t scanCode, bool state) override;
    void ResetKeyState() override;
    void SetDisabled(bool disabled) override;
};
