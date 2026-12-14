package pt.ua.tqs.mober.support.web;

import java.util.ArrayList;
import java.util.List;

import com.deque.html.axecore.playwright.AxeBuilder;
import com.microsoft.playwright.Page;

import static org.assertj.core.api.Assertions.assertThat;

public final class Accessibility {
	private Accessibility() {}

	public static void check(Page page) {
		var result = new AxeBuilder(page).withTags(List.of("wcag2a", "wcag2aa", "wcag21a", "wcag21aa")).analyze();
		assertThat(result.isErrored()).as("axe-core: %s", result.getErrorMessage()).isFalse();
		assertThat(result.getPasses()).as("Regras aplicadas em %s", page.url()).isNotEmpty();
		List<String> failures = new ArrayList<>();
		for (var rule : result.getViolations()) {
			for (var node : rule.getNodes()) {
				String issue = rule.getId() + " " + node.getImpact() + " " + node.getTarget();
				if ("critical".equals(node.getImpact()) || "serious".equals(node.getImpact())) {
					failures.add(issue);
				} else {
					System.out.println(page.url() + " " + issue);
				}
			}
		}
		for (var rule : result.getIncomplete()) {
			for (var node : rule.getNodes()) {
				System.out.printf("Revisão manual %s: %s %s%n", page.url(), rule.getId(), node.getTarget());
			}
		}
		System.out.printf("axe-core %s: %d regras passaram, %d violações, %d por rever%n",
				page.url(), result.getPasses().size(), result.getViolations().size(), result.getIncomplete().size());

		// O mínimo de 44 px é uma meta adicional do Manual de Qualidade.
		var size = page.viewportSize();
		try {
			page.setViewportSize(390, 844);
			Object small = page.locator("a[href], button, input, select, textarea").evaluateAll("""
					elements => elements.flatMap(el => {
					  const {width, height} = el.getBoundingClientRect();
					  if (!width || !height || (width >= 44 && height >= 44)) return [];
					  return [el.tagName + '#' + el.id + '.' + el.className + ' ' + width + 'x' + height];
					})
					""");
			if (small instanceof List<?> targets && !targets.isEmpty()) failures.add("Alvos pequenos: " + targets);
		} finally {
			page.setViewportSize(size.width, size.height);
		}
		assertThat(failures).as("Acessibilidade em %s", page.url()).isEmpty();
	}
}
