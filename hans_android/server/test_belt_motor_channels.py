import sys
import time

import pybelt
from pybelt.belt_controller import (
    BeltConnectionState,
    BeltController,
    BeltMode,
    BeltOrientationType,
    BeltVibrationTimerOption,
)


CHANNEL_INDEX = 0
INTENSITY = 15
ON_DURATION_MS = 250
PULSE_PERIOD_MS = 350


def main() -> int:
    belt_controller = BeltController()

    try:
        print("Scanning for devices advertising the pybelt service...")
        with pybelt.belt_scanner.create() as scanner:
            belts = scanner.scan()

        if not belts:
            print("No pybelt-compatible Bluetooth device found.")
            return 1

        for index, belt in enumerate(belts, start=1):
            print(f"{index}. {belt.name or 'Unknown'} ({belt.address})")

        try:
            selection = int(input("Select the device number to test: ")) - 1
        except ValueError:
            print("Enter a valid device number.")
            return 1

        if not 0 <= selection < len(belts):
            print("Device number is out of range.")
            return 1

        belt_controller.connect(belts[selection])
        if belt_controller.get_connection_state() != BeltConnectionState.CONNECTED:
            print("Connection failed.")
            return 1

        if not belt_controller.set_belt_mode(BeltMode.APP_MODE, wait_ack=True):
            print("Could not switch the device to app mode.")
            return 1

        print(
            f"Connected. Each test is one {ON_DURATION_MS} ms pulse "
            f"at intensity {INTENSITY}/100."
        )
        print("Record which physical direction vibrates for each mask bit.")

        recorded_mapping = {}
        for bit in range(6):
            mask = 1 << bit
            response = input(
                f"Press Enter to pulse bit {bit} (mask 0x{mask:02X}), "
                "or enter q to stop: "
            )
            if response.strip().lower() == "q":
                break

            sent = belt_controller.send_pulse_command(
                channel_index=CHANNEL_INDEX,
                orientation_type=BeltOrientationType.BINARY_MASK,
                orientation=mask,
                intensity=INTENSITY,
                on_duration_ms=ON_DURATION_MS,
                pulse_period=PULSE_PERIOD_MS,
                pulse_iterations=1,
                series_period=PULSE_PERIOD_MS,
                series_iterations=1,
                timer_option=BeltVibrationTimerOption.RESET_TIMER,
                exclusive_channel=False,
                clear_other_channels=False,
            )
            if not sent:
                raise RuntimeError(f"pybelt could not send mask 0x{mask:02X}.")

            time.sleep(ON_DURATION_MS / 1000)
            if not belt_controller.stop_vibration(channel_index=CHANNEL_INDEX):
                raise RuntimeError(f"pybelt could not stop mask 0x{mask:02X}.")
            direction = input(
                f"Observed direction for bit {bit} (LEFT/RIGHT/TOP/DOWN/"
                "FRONT/BACK/unknown): "
            ).strip().upper()
            recorded_mapping[bit] = direction or "UNRECORDED"

        print("\nRecorded motor mapping:")
        for bit in range(6):
            direction = recorded_mapping.get(bit, "not tested")
            print(f"  bit {bit} (mask 0x{1 << bit:02X}) -> {direction}")
        return 0
    finally:
        if belt_controller.get_connection_state() == BeltConnectionState.CONNECTED:
            belt_controller.stop_vibration()
            belt_controller.disconnect_belt()


if __name__ == "__main__":
    sys.exit(main())
