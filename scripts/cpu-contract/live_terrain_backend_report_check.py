#!/usr/bin/env python3
"""Fail-closed contract: a capability report states the live terrain backend, never a constant.

Measured in the 268-mod E2E leg (`runtime-e2e-268-amd-pr92-stack-scope`): the run's
`logs/facet-vulkan-device.json` said `effectiveTerrainBackend=opengl`,
`nativeTerrainImplemented=false`, `logicalDeviceCreated=false`, while the same run
printed `FACET_NATIVE_DEVICE name="AMD Radeon RX 6400 (RADV NAVI24)"` and presented
a world frame (12214 distinct colours). Both report classes declared those two fields
as compile-time constants, `/facet vulkan` told the player "Terrain still renders
with OpenGL", and the acceptance fixture asserted the constant - so the contradiction
could not fail.

The contract is that the value comes from the renderer at the one place that can see
it, that the report says where the value came from, and that the fixture checks
agreement instead of a constant. Nothing here inspects a GPU.
"""
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
DEVICE = ROOT / 'facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanDeviceReport.java'
COMMAND = ROOT / 'forge122/src/main/java/org/soutalab/facet/forge/FacetCommand.java'
STATUS = ROOT / 'forge122/src/main/java/org/soutalab/facet/forge/TerrainBackendStatus.java'
FIXTURE = ROOT / 'validation/client/src/main/java/org/soutalab/facet/validation/ValidationClient.java'
RENDERER_CLASS = 'org.soutalab.facet.vulkan.VulkanBackendAdapter'


def main():
    checks = []

    def require(label, ok):
        checks.append(bool(ok))
        print(('ok  ' if ok else 'FAIL') + label)

    for name, path in (('device bootstrap', DEVICE),):
        src = path.read_text(encoding='utf-8')
        require(f'{name}: no compile-time terrain-backend constant',
                'final String effectiveTerrainBackend = "opengl"' not in src
                and 'final boolean nativeTerrainImplemented' not in src)
        require(f'{name}: the fields are settable and default to an honest unknown',
                'String effectiveTerrainBackend = "unknown"' in src
                and 'boolean nativeTerrainImplemented = false' in src)
        require(f'{name}: the report records where the value came from',
                'terrainBackendSource' in src and 'not observed by the' in src)

    command = COMMAND.read_text(encoding='utf-8')
    require('the command fills the fields in from the live backend',
            'withLiveTerrainBackend(' in command and 'TerrainBackendStatus.nativeInstalled()' in command)
    require('the command no longer claims OpenGL unconditionally',
            'Terrain still renders with OpenGL' not in command)
    require('the bootstrap report path calls withLiveTerrainBackend',
            command.count('withLiveTerrainBackend(') >= 2)

    status = STATUS.read_text(encoding='utf-8')
    require('the live rule is the renderer class, not "some backend is installed"',
            RENDERER_CLASS in status and 'FacetBackends.current()' in status)

    fixture = FIXTURE.read_text(encoding='utf-8')
    require('the fixture no longer asserts the constant', 'equals("opengl") == false' not in fixture)
    require('the fixture asserts agreement with the live backend',
            'vulkanReportBackendAgreesWithLive' in fixture)

    if not all(checks):
        print(f'{checks.count(False)} contract check(s) failed')
        return 1
    print(f'{len(checks)} contract checks passed')
    return 0


if __name__ == '__main__':
    sys.exit(main())
