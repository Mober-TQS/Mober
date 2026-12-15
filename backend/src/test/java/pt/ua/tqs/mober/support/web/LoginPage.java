package pt.ua.tqs.mober.support.web;

import com.microsoft.playwright.Page;
import com.microsoft.playwright.options.AriaRole;

public record LoginPage(Page page) {
	public void login(String email, String password) {
		page.navigate("/index.html");
		page.getByLabel("Email").fill(email);
		page.getByLabel("Password").fill(password);
		page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Entrar")).click();
	}
}
