package pt.ua.tqs.mober.bdd;

import org.junit.platform.suite.api.ConfigurationParameter;
import org.junit.platform.suite.api.IncludeEngines;
import org.junit.platform.suite.api.SelectClasspathResource;
import org.junit.platform.suite.api.Suite;

import static io.cucumber.junit.platform.engine.Constants.GLUE_PROPERTY_NAME;
import static io.cucumber.junit.platform.engine.Constants.PLUGIN_PROPERTY_NAME;

/** Executa os cenários Gherkin; o relatório JSON é o que se envia para o Xray. */
@Suite
@IncludeEngines("cucumber")
@SelectClasspathResource("features")
@ConfigurationParameter(key = GLUE_PROPERTY_NAME, value = "pt.ua.tqs.mober.bdd")
@ConfigurationParameter(key = PLUGIN_PROPERTY_NAME, value = "pretty, json:target/cucumber-reports/cucumber.json")
// Nomes completos: com os curtos, exemplos de esquemas diferentes chamam-se todos "Example #1.1" e o Maven junta-os
@ConfigurationParameter(key = "cucumber.junit-platform.naming-strategy", value = "long")
class RunCucumberIT {
}
