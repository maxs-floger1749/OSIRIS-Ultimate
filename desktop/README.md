# OSIRIS Desktop

The desktop runtime is being developed independently of the stable Android app. The initial supported host targets are Windows 10/11, Linux, and macOS.

## Initial module

`analyst/` is a portable Python 3.11+ data-analysis package. It uses only the Python standard library, reads CSV files, calculates descriptive statistics, and emits JSON. It does not execute spreadsheet macros, scripts, formulas, or arbitrary code.

## Planned desktop capabilities

- local conversation UI and voice input/output;
- local model integration and optional remote model adapters;
- file and project workspace with explicit access grants;
- Analyst, Researcher, Programmer, Scientist, Vision, 3D, and Automation agents;
- encrypted device synchronization;
- user-visible permission prompts for sensitive actions.

The desktop UI and background service will be added after the shared request/response contracts and Analyst tests are stable.
