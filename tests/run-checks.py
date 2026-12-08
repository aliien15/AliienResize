#!/usr/bin/env python3
"""Build and inspect the deployable JAR; shared by pull request CI and manual verification."""
import argparse
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]


SOURCE = 'src/main/kotlin/com/aliiensmp/aliienResize/'
# Paths relative to SOURCE, without the .kt suffix. Shared paths can select
# multiple suites. Leave cross-cutting components unmapped to run everything.
SUITES = {
    'LayoutTest': ('converters/MenuLayoutConverter',),
    'DatabaseTest': tuple(f'database/options/{db}' for db in ('H2', 'MySQL', 'MariaDB', 'SQLite')),
    'CommandTest': (
        'commands/AdminCommands', 'commands/PlayerCommands', 'commands/AbstractResizeCommand',
        'listeners/WorldListener', 'listeners/PlayerConnectionListener',
        'utils/ResizeUtils', 'data/PlayerData', 'data/PlayerDataService', 'database/options/None',
    ),
    'EconomyTest': (
        'economy/currencyOptions/Experience', 'economy/currencyOptions/Vault',
        'economy/currencyOptions/CustomEconomy', 'hooks/VaultExpansion',
    ),
    'MenuTest': (
        'menus/main/ResizeMenu', 'menus/confirmation/ConfirmationMenu',
        'data/PlayerData', 'data/PlayerDataService',
    ),
    'PlaceholderTest': (
        'hooks/PapiExpansion', 'data/PlayerData', 'data/PlayerDataService', 'utils/ResizeUtils',
    ),
    'PlayerDataTest': ('data/PlayerData', 'data/PlayerDataService', 'database/options/None'),
    'PurchaseLogTest': ('utils/FileUtils',),
    'PurchaseTest': (
        'menus/main/ResizeMenu', 'menus/confirmation/ConfirmationMenu',
        'economy/currencyOptions/Experience', 'hooks/VaultExpansion',
        'utils/FileUtils', 'utils/ResizeUtils', 'data/PlayerData', 'data/PlayerDataService',
    ),
    'SettingsTest': (),  # Settings and Sizes affect other features, so always run all suites.
}

AFFECTED = {f'src/test/kotlin/{suite}.kt': {suite} for suite in SUITES}
for suite, components in SUITES.items():
    for component in components:
        AFFECTED.setdefault(SOURCE + component + '.kt', set()).add(suite)

SUPPORT_FILES = {'src/test/kotlin/PluginFixture.kt', 'src/test/kotlin/probe/ResizeProbe.kt'}


def selected_tests(base):
    """Only narrow a push if every changed path has known test coverage."""
    if not base or not re.fullmatch('[0-9a-f]{40}', base) or base == '0' * 40:
        return []

    sources = {p.relative_to(ROOT).as_posix() for p in (ROOT / 'src/test').rglob('*')
               if p.is_file()}
    sources.difference_update(SUPPORT_FILES)
    if sources != {f'src/test/kotlin/{suite}.kt' for suite in SUITES}:
        return []

    diff = subprocess.run(
        ['git', 'diff', '--name-only', '--no-renames', '-z', base, 'HEAD', '--'],
        cwd=ROOT, capture_output=True,
    )
    if diff.returncode:
        return []

    paths = diff.stdout.decode('utf-8', 'replace').rstrip('\0').split('\0')
    if any(path not in AFFECTED or not (ROOT / path).is_file() for path in paths):
        return []

    return sorted({suite for path in paths for suite in AFFECTED[path]})


def verify(directory, suites):
    print('Running ' + (', '.join(suites) if suites else 'all tests'), flush=True)
    selection = ['-Dtest=' + ','.join(suites)] if suites else []
    subprocess.run(
        ['mvn', '--batch-mode', '--no-transfer-progress', *selection, 'clean', 'verify'],
        cwd=directory, check=True,
    )

    reports = list((directory / 'target/surefire-reports').glob('TEST-*.xml'))
    if not reports or any(ET.parse(report).find('.//skipped') is not None for report in reports):
        raise SystemExit('Missing test results or skipped tests. Check Surefire reports.')

    coverage = ET.parse(directory / 'target/site/jacoco/jacoco.xml')
    for kind in ('LINE', 'BRANCH'):
        counter = coverage.find(f"counter[@type='{kind}']")
        covered = int(counter.get('covered'))
        total = covered + int(counter.get('missed'))
        print(f"{kind.title()} coverage for this run: {covered}/{total} ({covered / total:.1%})")

    subprocess.run(
        [sys.executable, str(directory / 'tests/verify-packaging.py')],
        cwd=directory, check=True,
    )


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--isolated', action='store_true',
                        help='Build a temporary copy without replacing local target files')
    parser.add_argument('--push-base', help='Previous push SHA for selective testing')
    args = parser.parse_args()

    if args.isolated:
        with tempfile.TemporaryDirectory(prefix='resize-pre-push-') as temporary:
            checkout = Path(temporary)
            shutil.copy2(ROOT / 'pom.xml', checkout / 'pom.xml')
            for directory in ('src', 'tests', 'libs', '.mvn'):
                if (ROOT / directory).exists():
                    shutil.copytree(ROOT / directory, checkout / directory)

            verify(checkout, [])
    else:
        verify(ROOT, selected_tests(args.push_base))


if __name__ == '__main__':
    main()
