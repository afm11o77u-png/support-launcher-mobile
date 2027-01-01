#pragma once

#include <algorithm>
#include <array>
#include <cstdint>

namespace chd_subchannel {

enum class ValidationReason : uint8_t
{
  Ok = 0,
  AllZeroPayload,
  InvalidCRC,
  UnsupportedADR,
  ControlDataMismatch,
  TrackMismatch,
  PositionMismatch,
};

struct ValidationResult
{
  bool valid = false;
  ValidationReason reason = ValidationReason::Ok;
};

inline constexpr const char* ReasonToString(ValidationReason reason)
{
  switch (reason)
  {
    case ValidationReason::Ok:
      return "ok";
    case ValidationReason::AllZeroPayload:
      return "all_zero_payload";
    case ValidationReason::InvalidCRC:
      return "invalid_crc";
    case ValidationReason::UnsupportedADR:
      return "unsupported_adr";
    case ValidationReason::ControlDataMismatch:
      return "control_data_mismatch";
    case ValidationReason::TrackMismatch:
      return "track_mismatch";
    case ValidationReason::PositionMismatch:
      return "position_mismatch";
    default:
      return "unknown";
  }
}

inline constexpr uint8_t ToBCD(uint32_t value)
{
  return static_cast<uint8_t>(((value / 10) << 4) | (value % 10));
}

inline uint16_t ComputeSubChannelQCRC(const std::array<uint8_t, 12>& data)
{
  uint16_t value = 0;
  for (size_t i = 0; i < 10; i++)
  {
    value ^= static_cast<uint16_t>(data[i]) << 8;
    for (int bit = 0; bit < 8; bit++)
    {
      if (value & 0x8000)
        value = static_cast<uint16_t>((value << 1) ^ 0x1021);
      else
        value = static_cast<uint16_t>(value << 1);
    }
  }
  return static_cast<uint16_t>(~value);
}

inline bool IsSubChannelQCRCValid(const std::array<uint8_t, 12>& data)
{
  const uint16_t expected = ComputeSubChannelQCRC(data);
  const uint16_t actual = (static_cast<uint16_t>(data[10]) << 8) | static_cast<uint16_t>(data[11]);
  return actual == expected;
}

inline ValidationResult ValidateSubChannelQForSector(const std::array<uint8_t, 12>& q_data,
                                                    bool expected_data,
                                                    uint32_t expected_track_number,
                                                    uint32_t expected_disc_lba)
{
  const bool all_zero_payload = std::all_of(q_data.begin(), q_data.begin() + 10, [](uint8_t b) { return b == 0; });
  if (all_zero_payload)
    return {false, ValidationReason::AllZeroPayload};

  if (!IsSubChannelQCRCValid(q_data))
    return {false, ValidationReason::InvalidCRC};

  const uint8_t adr = q_data[0] & 0x0F;
  if (adr != 1)
    return {false, ValidationReason::UnsupportedADR};

  const bool is_data = (q_data[0] & 0x40) != 0;
  if (is_data != expected_data)
    return {false, ValidationReason::ControlDataMismatch};

  const uint8_t expected_track_bcd =
      (expected_track_number == 0xAA) ? 0xAA : ToBCD(expected_track_number);
  if (q_data[1] != expected_track_bcd)
    return {false, ValidationReason::TrackMismatch};

  constexpr uint32_t kFramesPerSecond = 75;
  constexpr uint32_t kSecondsPerMinute = 60;
  const uint32_t frame = expected_disc_lba % kFramesPerSecond;
  const uint32_t total_seconds = expected_disc_lba / kFramesPerSecond;
  const uint32_t second = total_seconds % kSecondsPerMinute;
  const uint32_t minute = total_seconds / kSecondsPerMinute;

  if (q_data[7] != ToBCD(minute) || q_data[8] != ToBCD(second) || q_data[9] != ToBCD(frame))
    return {false, ValidationReason::PositionMismatch};

  return {true, ValidationReason::Ok};
}

} // namespace chd_subchannel
