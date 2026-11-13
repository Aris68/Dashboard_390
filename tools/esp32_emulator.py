#!/usr/bin/env python3
"""Emulates the Dash 390 ESP32 on a Windows PC.

Turns the PC's Bluetooth adapter into a BLE peripheral that exposes the same
service as the ESP32 (see docs/ESP32_BLE_PROTOCOL.md) and notifies telemetry
packets, so the Android app can be tested without the bike or the board.

Setup (once):
    pip install -r tools/requirements.txt

Run:
    python tools/esp32_emulator.py                    # simulated ride through the gears
    python tools/esp32_emulator.py --fixed 8600 97.3  # constant rpm / km/h
    python tools/esp32_emulator.py --sweep            # slow 0 -> 12000 rpm sweep
    python tools/esp32_emulator.py --rate 10          # packets per second (default 20)
    python tools/esp32_emulator.py --basic            # rpm and speed only (old 4 byte packet)

Stop with Ctrl+C.

Notes:
- Windows 10/11 only, Bluetooth must be on and the adapter must support the
  peripheral role (the script checks this).
- Windows advertises under the PC's own Bluetooth name, not "Dash390". The app
  also matches on the service UUID, so it still finds the PC.
- Close the app's connection to a real ESP32 first; the app connects to
  whichever device it sees first.
"""

import argparse
import asyncio
import math
import struct
import sys
import uuid

try:
    from winrt.windows.devices.bluetooth import BluetoothAdapter, BluetoothError
    from winrt.windows.devices.bluetooth.genericattributeprofile import (
        GattCharacteristicProperties,
        GattLocalCharacteristicParameters,
        GattServiceProvider,
        GattServiceProviderAdvertisementStatus,
        GattServiceProviderAdvertisingParameters,
    )
    from winrt.windows.devices.radios import RadioState
    from winrt.windows.storage.streams import DataWriter
except ImportError:
    sys.exit("Missing packages. Run:  pip install -r tools/requirements.txt  (Windows only)")

SERVICE_UUID = uuid.UUID("4d6f746f-4461-7368-3339-300000000001")
TELEMETRY_UUID = uuid.UUID("4d6f746f-4461-7368-3339-300000000002")


FLAG_CHECK_ENGINE = 0x01
FLAG_WARNING = 0x02
FLAG_TC_ON = 0x04
FLAG_ABS_ON = 0x08
FLAG_CRUISE_ON = 0x10
FLAG_LEFT_INDICATOR = 0x20
FLAG_RIGHT_INDICATOR = 0x40
SPARE_UNUSED = 0xFFFF


def encode(rpm: float, speed_kmh: float, gear=None, fuel=None, coolant=None, lean=None,
           flags: int = FLAG_TC_ON | FLAG_ABS_ON, odo_km=None, extra_flags: int = 0,
           spare=(None, None, None)) -> bytes:
    """20 bytes little-endian, see docs/ESP32_BLE_PROTOCOL.md. None = "unknown" marker."""
    rpm_i = max(0, min(65535, round(rpm)))
    speed_i = max(0, min(65535, round(speed_kmh * 10)))
    gear_b = 0xFF if gear is None else max(0, min(6, gear))
    fuel_b = 0xFF if fuel is None else max(0, min(100, round(fuel)))
    coolant_b = 0xFF if coolant is None else max(0, min(254, round(coolant) + 40))
    lean_b = -128 if lean is None else max(-127, min(127, round(lean)))
    odo_i = 0xFFFFFFFF if odo_km is None else max(0, min(0xFFFFFFFE, round(odo_km * 10)))
    spare_i = [SPARE_UNUSED if v is None else max(0, min(0xFFFE, round(v))) for v in spare]
    return struct.pack("<HHBBBbBIBHHH", rpm_i, speed_i, gear_b, fuel_b, coolant_b, lean_b, flags & 0xFF,
                       odo_i, extra_flags & 0xFF, *spare_i)


class Extras:
    """Slowly changing values that ride along with rpm and speed."""

    def __init__(self, rate_hz: float):
        self.dt = 1.0 / rate_hz
        self.t = 0.0
        self.fuel = 62.0
        self.coolant = 35.0
        self.odo_km = 12345.0

    def step(self, kmh: float, gear, cruise: bool = False) -> dict:
        self.t += self.dt
        self.coolant = min(96.0, self.coolant + 1.5 * self.dt)
        self.fuel -= 0.12 * self.dt
        if self.fuel < 5.0:
            self.fuel = 100.0
        self.odo_km += kmh * self.dt / 3600.0
        flags = FLAG_ABS_ON
        if int(self.t / 20) % 3 != 2:
            flags |= FLAG_TC_ON
        if cruise:
            flags |= FLAG_CRUISE_ON
        if int(self.t / 15) % 4 == 3:
            flags |= FLAG_CHECK_ENGINE
        if int(self.t / 25) % 3 == 2:
            flags |= FLAG_WARNING
        lean = math.sin(self.t * 0.9) * min(48.0, kmh * 0.6)
        # Turn signal lamps flash at 1.5 Hz into each bend.
        if (self.t * 1.5) % 1.0 < 0.5:
            if lean <= -15:
                flags |= FLAG_LEFT_INDICATOR
            elif lean >= 15:
                flags |= FLAG_RIGHT_INDICATOR
        return dict(gear=gear, fuel=self.fuel, coolant=self.coolant, lean=lean, flags=flags, odo_km=self.odo_km)


def ride(rate_hz: float):
    """Accelerates through six gears to the redline, brakes back down, waits in neutral. Forever."""
    kmh_per_1000 = [5.2, 7.6, 9.8, 11.9, 13.8, 15.4]
    dt = 1.0 / rate_hz
    extras = Extras(rate_hz)
    rpm, gear, braking, stopped = 1600.0, 0, False, 4.0
    while True:
        if stopped > 0.0:
            stopped -= dt
            yield 1500.0, 0.0, extras.step(0.0, 0)
            continue
        if not braking:
            rpm += (4500.0 - gear * 540.0) * dt
            if rpm >= 11400.0:
                if gear < len(kmh_per_1000) - 1:
                    rpm *= kmh_per_1000[gear] / kmh_per_1000[gear + 1]
                    gear += 1
                else:
                    braking = True
        else:
            rpm -= 3300.0 * dt
            if rpm <= 4200.0 and gear > 0:
                rpm *= kmh_per_1000[gear] / kmh_per_1000[gear - 1]
                gear -= 1
            elif rpm <= 1600.0:
                braking = False
                stopped = 4.0
        kmh = rpm / 1000.0 * kmh_per_1000[gear]
        cruise = gear == len(kmh_per_1000) - 1 and not braking
        yield rpm, kmh, extras.step(kmh, gear + 1, cruise)


def sweep(rate_hz: float):
    """0 -> 12000 -> 0 rpm over 20 s, speed proportional (0..180 km/h)."""
    step = 12000.0 / (10.0 * rate_hz)
    extras = Extras(rate_hz)
    rpm, direction = 0.0, 1
    while True:
        rpm += step * direction
        if rpm >= 12000.0:
            rpm, direction = 12000.0, -1
        elif rpm <= 0.0:
            rpm, direction = 0.0, 1
        yield rpm, rpm * 0.015, extras.step(rpm * 0.015, None)


def fixed(rpm: float, speed_kmh: float):
    """Constant values; gear 4, 62 % fuel, 87 C, upright, TC and ABS on, 12345 km."""
    extras = dict(gear=4, fuel=62, coolant=87, lean=0, flags=FLAG_TC_ON | FLAG_ABS_ON, odo_km=12345.0)
    while True:
        yield rpm, speed_kmh, extras


async def main() -> int:
    parser = argparse.ArgumentParser(description="Dash 390 ESP32 BLE emulator")
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--fixed", nargs=2, type=float, metavar=("RPM", "KMH"),
                      help="send constant values")
    mode.add_argument("--sweep", action="store_true", help="slow 0-12000 rpm sweep")
    parser.add_argument("--basic", action="store_true",
                        help="send only the first 4 bytes (rpm and speed), like the first firmware")
    parser.add_argument("--rate", type=float, default=20.0, help="packets per second (default 20)")
    args = parser.parse_args()
    if not 1.0 <= args.rate <= 100.0:
        parser.error("--rate must be between 1 and 100")

    adapter = await BluetoothAdapter.get_default_async()
    if adapter is None:
        print("No Bluetooth adapter found (is Bluetooth switched on?).")
        return 1
    if not adapter.is_peripheral_role_supported:
        print("This Bluetooth adapter cannot act as a BLE peripheral.")
        return 1
    radio = await adapter.get_radio_async()
    if radio is None or radio.state != RadioState.ON:
        print("Bluetooth is switched off. Turn it on in Windows settings and run this again.")
        return 1

    result = await GattServiceProvider.create_async(SERVICE_UUID)
    if result.error != BluetoothError.SUCCESS:
        print(f"Could not create the GATT service: {result.error!r} (is Bluetooth switched on?)")
        return 1
    provider = result.service_provider

    params = GattLocalCharacteristicParameters()
    params.characteristic_properties = GattCharacteristicProperties.NOTIFY
    chr_result = await provider.service.create_characteristic_async(TELEMETRY_UUID, params)
    if chr_result.error != BluetoothError.SUCCESS:
        print(f"Could not create the telemetry characteristic: {chr_result.error!r}")
        return 1
    telemetry = chr_result.characteristic

    adv = GattServiceProviderAdvertisingParameters()
    adv.is_connectable = True
    adv.is_discoverable = True
    provider.start_advertising(adv)

    # start_advertising() returns immediately; Windows reports the outcome through the status.
    status = provider.advertisement_status
    for _ in range(50):
        if status != GattServiceProviderAdvertisementStatus.CREATED:
            break
        await asyncio.sleep(0.1)
        status = provider.advertisement_status
    if status == GattServiceProviderAdvertisementStatus.STARTED_WITHOUT_ALL_ADVERTISEMENT_DATA:
        print("Warning: Windows could not fit the service UUID in the advertisement; "
              "the app may not find this PC.")
    elif status != GattServiceProviderAdvertisementStatus.STARTED:
        print(f"Windows did not start advertising (status {status.name}). "
              "Check that Bluetooth is on and no other program is using the adapter as a peripheral.")
        return 1

    if args.fixed:
        source, label = fixed(*args.fixed), "fixed values"
    elif args.sweep:
        source, label = sweep(args.rate), "rpm sweep"
    else:
        source, label = ride(args.rate), "simulated ride"

    print(f"Advertising Dash 390 service, sending {label} at {args.rate:g} Hz. Ctrl+C to stop.")
    period = 1.0 / args.rate
    loop = asyncio.get_running_loop()
    next_tick = loop.time()
    was_subscribed = None
    sent = 0
    try:
        while True:
            if radio.state != RadioState.ON:
                print("\nBluetooth was switched off. Stopping.")
                return 1
            if provider.advertisement_status == GattServiceProviderAdvertisementStatus.ABORTED:
                print("\nWindows aborted advertising. Stopping.")
                return 1
            rpm, kmh, extras = next(source)
            subscribers = len(telemetry.subscribed_clients)
            if (subscribers > 0) != was_subscribed:
                was_subscribed = subscribers > 0
                print("\n" + ("App connected." if was_subscribed else "Waiting for the app to connect..."))
            if subscribers > 0:
                writer = DataWriter()
                packet = encode(rpm, kmh, **extras)
                writer.write_bytes(packet[:4] if args.basic else packet)
                await telemetry.notify_value_async(writer.detach_buffer())
                sent += 1
            print(f"\r  rpm {rpm:6.0f}   speed {kmh:6.1f} km/h   packets sent {sent}   ", end="", flush=True)
            next_tick += period
            await asyncio.sleep(max(0.0, next_tick - loop.time()))
    finally:
        provider.stop_advertising()
        print("\nStopped.")


if __name__ == "__main__":
    try:
        sys.exit(asyncio.run(main()))
    except KeyboardInterrupt:
        pass
