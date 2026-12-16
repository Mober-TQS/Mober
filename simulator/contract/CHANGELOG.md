# Changelog

All notable changes to the contract are recorded here.
The format follows [Keep a Changelog](https://keepachangelog.com/), and the version numbers follow
[semantic versioning](https://semver.org/) as described in the
[change policy](README.md#versioning-and-change-policy).

## 1.1.0

Only additions, so a 1.0.0 consumer keeps working.

- New commands: `park` (with `hubId` and an optional `position`), `charge_on`, `charge_off` and
  `clear_fault`.
- New optional telemetry field `chargingEnabled`.
- New rejection reason `UNKNOWN_HUB`.

## 1.0.0

First version of the contract.

- Topics for telemetry, events, commands (`lock`, `unlock`, `ping`) and responses.
- Message envelope with `schemaVersion`, `messageId`, `type`, `timestamp`, `fleetId`, `vehicleId`
  and `data`.
- JSON Schemas (draft 2020-12) for the envelope, telemetry, event, command and response.
- Valid and invalid example messages, checked by `npm run validate`.
- Versioning and change policy.
