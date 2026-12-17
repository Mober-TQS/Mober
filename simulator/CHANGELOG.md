# Changelog

All notable changes to the simulator are recorded here. Changes to the message contract itself are
in [contract/CHANGELOG.md](contract/CHANGELOG.md).
The format follows [Keep a Changelog](https://keepachangelog.com/), and the version numbers follow
[semantic versioning](https://semver.org/). The simulator has its own version; each release says
which contract version it implements (see [Releases](README.md#releases)).

## [Unreleased]

Implements contract 1.1.0.

### Added

- `park` command: locks a vehicle at the hub the platform says, wherever it was.
- `charge_on` and `charge_off` commands, and `chargingEnabled` in the telemetry: only the vehicles the
  platform wants charge while parked.
- `clear_fault` command: repairs a vehicle and publishes `FAULT_CLEARED`.
- Temporary lock mid-trip (`PAUSED` state): a `lock` between hubs pauses the trip in place instead of
  being rejected, and an `unlock` resumes it; both publish a `LOCK_CHANGED` event.

### Changed

- A `lock` between hubs is no longer rejected with `NOT_AT_HUB`.
- A trip started by the platform no longer stops at the first hub: the vehicle rides on to another hub
  until it is parked, so its position and battery keep changing.
- A paused vehicle with a `WARNING` fault can resume its trip; only a `CRITICAL` fault stops it.

## [1.0.0] - 2026-11-18

Implements contract 1.0.0.

### Added

- Telemetry published over MQTT (retained, QoS 1) on `fleet/{fleetId}/vehicles/{vehicleId}/telemetry`.
- Scenario file (YAML) with hubs, vehicles and simulation parameters, validated at start-up.
- Simulation engine with a configurable emission interval and a seed for reproducible runs.
- Battery model: drain while riding, charge while parked at a hub.
- Trips between hubs, started automatically or by an `unlock` command.
- `lock`, `unlock` and `ping` commands, answered once each on the `responses` topic.
- Fault events (`FAULT_RAISED`, `FAULT_CLEARED`), random or scripted in the scenario.
- High-rate mode for load tests (`load-test.yml`, 1000 readings/s) with the effective rate in the log.
- Contract tests: every emitted message is validated against `contract/schemas`.
- Docker Compose example with an MQTT broker, and a commented scenario template, in `examples/`.
- Versioned Docker images and GitHub releases created from `v*` tags.
- Issue templates for bug reports, contract change requests and questions.
