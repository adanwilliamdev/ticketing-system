"""Captura os prints do README a partir da aplicação em execução.

Uso:
    pip install playwright && playwright install chromium
    docker compose --profile app up --build -d
    python scripts/capturar_prints.py

O script cria uma conta, uma reserva e um pagamento no banco de demonstração.
"""
from pathlib import Path
from uuid import uuid4

from playwright.sync_api import sync_playwright

BASE = "http://localhost:8080"
OUT = Path(__file__).resolve().parent.parent / "docs" / "screenshots"

with sync_playwright() as p:
    browser = p.chromium.launch()
    page = browser.new_page(viewport={"width": 1280, "height": 900}, color_scheme="light")

    email = f"demo-{uuid4().hex[:8]}@example.com"
    page.goto(f"{BASE}/register")
    page.fill("#email", email)
    page.fill("#password", "senha-de-demonstracao")
    page.get_by_role("button", name="Cadastrar").click()
    page.wait_for_url("**/login")
    page.fill("#email", email)
    page.fill("#password", "senha-de-demonstracao")
    page.get_by_role("button", name="Entrar").click()
    page.wait_for_url(f"{BASE}/**")

    page.goto(BASE, wait_until="networkidle")
    page.screenshot(path=OUT / "eventos.png")

    page.locator("a.card-link").first.click()
    page.wait_for_load_state("networkidle")
    page.locator("label.seat:has(input:enabled)").first.click()
    page.screenshot(path=OUT / "assentos.png")

    page.get_by_role("button", name="Reservar este assento").click()
    page.wait_for_url("**/reservations/**")
    page.screenshot(path=OUT / "reserva.png", full_page=True)

    page.get_by_role("button", name="Confirmar pagamento").click()
    page.get_by_text("Pagamento confirmado!").wait_for()
    page.screenshot(path=OUT / "confirmacao.png", full_page=True)

    browser.close()
