# OSIRIS Experimental Lab

Selected research profile: `hybrid_all` with `sandbox` autonomy.

The lab explores three complementary research tracks:
1. **Hybrid self-model** — explicit model of system state, capabilities, limitations, and current task.
2. **Cognitive architecture** — experimental attention, working memory, planning, and metacognitive review.
3. **Adaptive strategies** — evaluation-driven learning of plans and skills from approved feedback.

These mechanisms can model aspects of cognition. They do not prove subjective experience, sentience, or consciousness.

## Mandatory isolation boundary

The lab must run as a separate process and use a separate data directory and database. It receives no stable OSIRIS credentials, personal memory, or unrestricted filesystem access. Network access is disabled by default.

Experiments operate on synthetic or explicitly imported copies of data. File export, network access, tool execution, and changes outside the sandbox require explicit user approval. The lab cannot edit, deploy, or update the stable Android or desktop applications.

Every experiment records its inputs, policy decisions, outputs, resource usage, and reset identifier. A reset must return the lab to a clean baseline without affecting stable OSIRIS data.

## Initial implementation status

This directory defines the safety contract only. The isolated runtime, resource limits, and experiment manager are future implementation tasks and must be tested before enabling autonomous experiments.
