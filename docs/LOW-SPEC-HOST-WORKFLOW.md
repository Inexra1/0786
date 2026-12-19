# Low-Spec Development Host Workflow

## Reported development laptop

- CPU: Intel Pentium 3825U
- RAM: 4 GB DDR3L
- Storage: mechanical hard drive (HDD)
- Operating system: confirm before installing host tools; Windows 10 was previously reported, but verify current state.

This machine is suitable for repository work, read-only ADB collection, documentation, shell scripts, and small Rust components. It is not a sensible local host for a full Android platform build.

## Work that can stay on this laptop

- Git and GitHub source management.
- Android Platform Tools (ADB/Fastboot) for read-only device discovery.
- Capturing and reviewing device baseline reports.
- Editing Rust, shell, and documentation files.
- Running small Rust unit-test suites and formatting/lint checks when memory permits.
- Reviewing build manifests, device trees, kernel configuration, and CI output.

Keep diagnostic captures local and review them for identifiers before sharing. Do not commit raw device logs or proprietary vendor files.

## Work that should use a separate Linux build host

A full Android ROM build should be performed on a supported 64-bit Linux environment with substantially more memory and fast storage. Planning targets:

- 16 GB RAM as a constrained lower planning target; 32 GB or more is preferable for a smoother build.
- SSD storage, not a mechanical HDD.
- Roughly 200–300 GB or more of free SSD space as an initial planning allowance for source checkout, prebuilts, build outputs, and working room. Actual requirements depend on Android branch, build configuration, and cleanup strategy.
- A modern multi-core CPU and reliable network connection.

These are project planning estimates, not guarantees or official minimum specifications. Recheck the chosen Android branch's current build documentation before provisioning a host.

## Recommended project split

1. Use the existing laptop for ADB, source editing, Rust tests, and CI-triggering commits.
2. Capture and review the Redmi Note 6 Pro baseline before selecting the final Android base.
3. Pin the exact device tree, shared tree, kernel, proprietary-file manifests, and source revisions.
4. Only after the source and vendor inputs pass review, provision a separate Linux build machine or suitable hosted build environment.
5. Build images there, then inspect image metadata and partition fit before any device test.

Do not attempt a full source sync or build on the 4 GB HDD laptop. Avoid filling its drive with large source trees or build artifacts. Do not purchase hardware or pay for a hosted machine until the project has a pinned, buildable source plan and a realistic storage estimate.

## Current status

No ROM build has been attempted on this laptop. The current next task remains read-only ADB discovery from the returned phone. Battery runtime is a secondary optimisation target; stability, hardware compatibility, and memory safety take priority.
