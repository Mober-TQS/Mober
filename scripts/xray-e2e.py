"""Consolida os resultados Playwright para uma Test Execution JUnit no Xray Cloud."""
from pathlib import Path
import re
import sys
import xml.etree.ElementTree as ET

# Usar as histórias de negócio, não as chaves dos testes Cucumber.
REQUIREMENTS = {
    "AccountWebIT": 38,
    "CourierHistoryWebIT": 359,
    "FleetWebIT": 352,
    "HubDiscoveryWebIT": 37,
    "PricingWebIT": 121,
    "ReservationWebIT": 54,
    "ReturnAvailabilityWebIT": 116,
}
METHODS = {
    "PickupBatteryWebIT": {
        "courierPicksUpReservedBikeAndKeepsActiveRideAfterReload": (54, 117),
        "courierUnlocksBikeAndSeesReplacementAtFirstReadingBelowThreshold": (114, 115),
    },
    "TicketWebIT": {
        "administratorCreatesAndAssignsATicket": (120,),
        "ticketsAtRiskOrLateStandOut": (120,),
        "anOperatorCannotOpenThePage": (120,),
        "anOperatorListsProblemsAndClaimsAnOpenTicket": (118,),
        "onlyAnOperatorCanOpenTheMaintenancePage": (118,),
        "anOperatorClosesAClaimedTicketFromThePage": (119,),
        "closingATicketOfABicycleOutsideAHubRequiresChoosingOne": (119,),
        "withAnotherBlockingTicketTheFormDoesNotAskForAHub": (119,),
        "theAdministratorSeesTheRepairNotes": (119, 120),
    },
}


def requirements(case):
    name = case.attrib["classname"].split(".")[-1]
    method = case.attrib["name"].split("(")[0]
    if name in REQUIREMENTS:
        keys = (REQUIREMENTS[name],)
    elif not method and name in METHODS:
        # A classe falhou antes de correr os testes: afeta todas as suas histórias.
        keys = sorted({key for keys in METHODS[name].values() for key in keys})
    else:
        keys = METHODS.get(name, {}).get(method)
        if not keys:
            raise ValueError(f"Falta associar uma história a {name}.{method}")
    return ",".join(f"SCRUM-{key}" for key in keys)


def consolidate(reports):
    summary = ET.parse(reports / "e2e-summary.xml")
    expected = int(summary.findtext("completed"))
    suites = ET.Element("testsuites")
    seen = set()
    for path in sorted(reports.glob("TEST-*WebIT.xml")):
        source = ET.parse(path).getroot()
        suite = ET.SubElement(suites, "testsuite", {
            key: source.attrib[key] for key in ("name", "time", "tests", "errors", "failures", "skipped")
        })
        for case in source.findall("testcase"):
            identity = (case.attrib["classname"], case.attrib["name"])
            if identity in seen:
                raise ValueError(f"Resultado duplicado: {identity}")
            seen.add(identity)
            # Omitir propriedades da JVM, logs e dados da aplicação.
            test = ET.SubElement(suite, "testcase", case.attrib)
            if not case.attrib["name"]:
                test.set("name", "preparação da classe")
            props = ET.SubElement(test, "properties")
            ET.SubElement(props, "property", name="requirements", value=requirements(case))
            for status in ("failure", "error", "skipped"):
                node = case.find(status)
                if node is not None:
                    ET.SubElement(test, status, type=node.get("type", status))
    if not expected or len(seen) != expected:
        raise ValueError(f"Relatório incompleto: {len(seen)} resultados para {expected} testes")
    return suites


def unmapped(sources):
    """Testes *WebIT do código-fonte que ainda não têm uma história associada."""
    missing = []
    for path in sorted(sources.rglob("*WebIT.java")):
        if path.stem in REQUIREMENTS:
            continue
        tests = re.findall(r"@(?:Test|ParameterizedTest)\b.*?\bvoid\s+(\w+)\s*\(", path.read_text(encoding="utf-8"), re.DOTALL)
        mapped = METHODS.get(path.stem, {})
        missing += [f"{path.stem}.{test}" for test in tests if test not in mapped]
    return missing


if __name__ == "__main__":
    if sys.argv[1:] == ["--check"]:
        missing = unmapped(Path(__file__).resolve().parents[1] / "backend" / "src" / "test" / "java")
        if missing:
            sys.exit("Falta associar uma história em scripts/xray-e2e.py a: " + ", ".join(missing))
        print("Todos os testes *WebIT têm uma história associada.")
        sys.exit()
    target = Path(__file__).resolve().parents[1] / "backend" / "target"
    root = consolidate(target / "failsafe-reports")
    ET.indent(root)
    ET.ElementTree(root).write(target / "xray-e2e.xml", encoding="utf-8", xml_declaration=True)
    print(f"Xray: {len(root)} classes, {len(root.findall('.//testcase'))} resultados")
