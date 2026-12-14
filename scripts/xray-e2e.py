"""Consolida os resultados Playwright para uma Test Execution JUnit no Xray Cloud."""
from pathlib import Path
import xml.etree.ElementTree as ET

# Usar as histórias de negócio, não as chaves dos testes Cucumber.
REQUIREMENTS = {
    "AccountWebIT": 38,
    "HubDiscoveryWebIT": 37,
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
            props = ET.SubElement(test, "properties")
            ET.SubElement(props, "property", name="requirements", value=requirements(case))
            for status in ("failure", "error", "skipped"):
                node = case.find(status)
                if node is not None:
                    ET.SubElement(test, status, type=node.get("type", status))
    if not expected or len(seen) != expected:
        raise ValueError(f"Relatório incompleto: {len(seen)} resultados para {expected} testes")
    return suites


if __name__ == "__main__":
    target = Path(__file__).resolve().parents[1] / "backend" / "target"
    root = consolidate(target / "failsafe-reports")
    ET.indent(root)
    ET.ElementTree(root).write(target / "xray-e2e.xml", encoding="utf-8", xml_declaration=True)
    print(f"Xray: {len(root)} classes, {len(root.findall('.//testcase'))} resultados")
