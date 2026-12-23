#!/usr/bin/env python3
"""Valida os resultados XML dos testes instrumentados.

O Gradle/AndroidJUnitRunner considera testes pulados por `assumeTrue` como sucesso
("0 failures"). Este script falha se:
- não houver nenhum resultado XML;
- houver teste com failure/error;
- uma classe inteira tiver sido pulada (todos os testes com `<skipped/>`);
- alguma classe exigida por `--require-class` não aparecer ou estiver inteira pulada.

Classes manuais conhecidas podem ser liberadas explicitamente com
`--allow-skipped-class` (ex.: `AlwaysListeningControlDeviceTest`); uma classe exigida
continua falhando mesmo que esteja na lista de liberadas.
"""

import argparse
import sys
import xml.etree.ElementTree as ET
from collections import defaultdict
from pathlib import Path


def expand_classes(values):
    classes = []
    for value in values or []:
        for item in value.split(","):
            name = item.strip().split("#", 1)[0]
            if name:
                classes.append(name)
    return classes


def parse_results(results_dir):
    classes = defaultdict(lambda: {"total": 0, "skipped": 0, "failed": 0})
    xml_files = sorted(Path(results_dir).rglob("*.xml"))
    parsed_files = 0
    for xml_path in xml_files:
        try:
            root = ET.parse(xml_path).getroot()
        except ET.ParseError as exc:
            raise SystemExit(f"XML inválido em {xml_path}: {exc}")
        if root.tag not in ("testsuite", "testsuites"):
            continue
        parsed_files += 1
        for suite in root.iter("testsuite"):
            suite_name = suite.attrib.get("name", "")
            for case in suite.findall("testcase"):
                classname = case.attrib.get("classname") or suite_name
                if not classname:
                    continue
                skipped = case.find("skipped") is not None
                failed = (
                    case.find("failure") is not None
                    or case.find("error") is not None
                )
                stats = classes[classname]
                stats["total"] += 1
                stats["skipped"] += 1 if skipped else 0
                stats["failed"] += 1 if failed else 0
    return classes, parsed_files


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "results_dir",
        nargs="?",
        default="app/build/outputs/androidTest-results",
        help="diretório com os XMLs de resultado (padrão: %(default)s)",
    )
    parser.add_argument(
        "--require-class",
        action="append",
        default=[],
        help="classe (ou lista separada por vírgula) que precisa ter sido executada",
    )
    parser.add_argument(
        "--allow-skipped-class",
        action="append",
        default=[],
        help="classe manual conhecida que pode ser pulada por inteiro",
    )
    args = parser.parse_args()

    results_dir = Path(args.results_dir)
    if not results_dir.is_dir():
        raise SystemExit(f"diretório de resultados inexistente: {results_dir}")

    classes, parsed_files = parse_results(results_dir)
    if parsed_files == 0 or not classes:
        raise SystemExit(
            f"nenhum resultado XML de teste instrumentado encontrado em {results_dir}"
        )

    required = set(expand_classes(args.require_class))
    allowed = set(expand_classes(args.allow_skipped_class))
    problems = []

    for classname in sorted(required):
        if classname not in classes:
            problems.append(f"classe exigida sem resultado: {classname}")

    total_tests = skipped_tests = failed_tests = 0
    for classname in sorted(classes):
        stats = classes[classname]
        total = stats["total"]
        skipped = stats["skipped"]
        failed = stats["failed"]
        executed = total - skipped
        total_tests += total
        skipped_tests += skipped
        failed_tests += failed

        if failed > 0:
            problems.append(
                f"{classname}: {failed} teste(s) com falha/erro"
            )
        if executed == 0:
            if classname in required:
                problems.append(
                    f"{classname}: classe exigida foi pulada por inteiro "
                    f"({skipped}/{total} pulados)"
                )
            elif classname in allowed:
                print(
                    f"Classe manual pulada (permitida): {classname} "
                    f"({skipped}/{total} pulados)"
                )
            else:
                problems.append(
                    f"{classname}: classe inteira pulada ({skipped}/{total} pulados)"
                )

    print(
        f"Resultados instrumentados: {len(classes)} classe(s), {total_tests} teste(s), "
        f"{total_tests - skipped_tests} executado(s), {skipped_tests} pulado(s), "
        f"{failed_tests} falha(s)/erro(s) [{parsed_files} XML(s)]"
    )

    if problems:
        print("Falha na verificação dos testes instrumentados:", file=sys.stderr)
        for problem in problems:
            print(f"  - {problem}", file=sys.stderr)
        return 1

    if required:
        print("Classes exigidas executadas: " + ", ".join(sorted(required)))
    return 0


if __name__ == "__main__":
    sys.exit(main())
