"""Exercise the browser-facing BFF protocol using HTTP and a cookie jar.

Run only against an isolated QuickRide installation. Creates three fixture users.
"""
import concurrent.futures
import http.cookiejar
import json
import os
import secrets
import time
from html.parser import HTMLParser
from urllib.error import HTTPError
from urllib.parse import urlencode, urlsplit, parse_qs
from urllib.request import Request, build_opener, HTTPCookieProcessor

from configure import REALM, request

ORIGIN = os.getenv("APP_ORIGIN", "http://localhost:3000")


class LoginForm(HTMLParser):
    def __init__(self, html):
        super().__init__()
        self.action = None
        self.feed(html)

    def handle_starttag(self, tag, attrs):
        attributes = dict(attrs)
        if tag == "form" and attributes.get("id") == "kc-form-login":
            self.action = attributes["action"]


class Browser:
    def __init__(self):
        # Desktop browsers accept Secure cookies on HTTP localhost.
        assert urlsplit(ORIGIN).hostname == "localhost"
        self.cookies = http.cookiejar.CookieJar(
            http.cookiejar.DefaultCookiePolicy(secure_protocols=("https", "wss", "http")))
        self.opener = build_opener(HTTPCookieProcessor(self.cookies))

    def call(self, path, data=None, headers=None, expected=200, method=None):
        url = path if path.startswith("http") else ORIGIN + path
        try:
            result = self.opener.open(Request(url, data, headers or {}, method=method), timeout=15)
        except HTTPError as error:
            assert error.code == expected, f"{urlsplit(url).path}: got {error.code}, expected {expected}"
            return error
        assert result.status == expected, f"{urlsplit(url).path}: got {result.status}, expected {expected}"
        return result

    def api(self, path, payload=None, expected=200, csrf=True, method=None):
        headers = {}
        body = None
        if payload is not None:
            headers["Content-Type"] = "application/json"
            body = json.dumps(payload).encode()
            if csrf:
                token = self.api("/csrf")
                headers[token["headerName"]] = token["token"]
        with self.call("/api" + path, body, headers, expected, method) as result:
            return json.load(result) if expected == 200 else None

    def socket(self, csrf=True, origin=ORIGIN):
        import websocket

        cookie = "; ".join(f"{item.name}={item.value}" for item in self.cookies if item.name == "SESSION")
        socket = websocket.create_connection(ORIGIN.replace("http:", "ws:") + "/ws/websocket",
                                            origin=origin, cookie=cookie, timeout=8)
        header = ""
        if csrf:
            token = self.api("/csrf")
            header = f"{token['headerName']}:{token['token']}\n"
        socket.send("CONNECT\naccept-version:1.2\nhost:localhost\n" + header + "\n\0")
        return socket

    def login(self, user=None, password=None):
        with self.call("/oauth2/authorization/keycloak") as response:
            redirected = response.url
            html = response.read().decode()
        if user:
            query = parse_qs(urlsplit(redirected).query)
            assert query["code_challenge_method"] == ["S256"] and query["state"] and query["nonce"]
            action = LoginForm(html).action
            assert action and urlsplit(action).port == 8180
            with self.call(action, urlencode({"username": user, "password": password}).encode(),
                           {"Content-Type": "application/x-www-form-urlencoded"}) as response:
                assert response.url.rstrip("/") == ORIGIN, "Login did not return to the app"
        else:
            assert redirected.rstrip("/") == ORIGIN, "Keycloak SSO did not return to the app"


def smoke():
    def bootstrap():
        return request("/realms/master/protocol/openid-connect/token", "POST", {
            "client_id": "admin-cli", "grant_type": "password", "username": "bootstrap",
            "password": os.environ["KC_ADMIN_PASSWORD"],
        }, form=True)["access_token"]

    def fixture():
        browser = Browser()
        email = "smoke-" + secrets.token_hex(8) + "@example.test"
        password = secrets.token_urlsafe(25)
        request(REALM + "/users", "POST", {
            "username": email, "email": email, "enabled": True, "emailVerified": True,
            "firstName": "QuickRide", "lastName": "Smoke",
            "credentials": [{"type": "password", "value": password, "temporary": False}],
        }, token=bootstrap())
        subject = request(REALM + "/users?exact=true&username=" + email, token=bootstrap())[0]["id"]
        browser.login(email, password)
        assert browser.api("/me")["role"] is None
        return browser, subject

    Browser().api("/me", expected=401)
    rider, rider_subject = fixture()
    driver, _ = fixture()
    another, _ = fixture()
    profile = {"name": "Smoke Tester", "phone": "5550100"}
    rider.api("/rides/driver/1", expected=403)
    rider.api("/onboarding/rider", profile, expected=403, csrf=False)
    for browser, role in ((rider, "rider"), (driver, "driver"), (another, "driver")):
        user = browser.api("/me")["userId"]
        browser.api("/onboarding/" + role, profile, expected=204)
        browser.api("/me", expected=401)
        browser.login()
        data = browser.api("/me")
        assert data["userId"] == user and data["role"] == role.upper() and data["onboardingCompleted"]
        assert set(data) == {"userId", "email", "role", "onboardingCompleted"}
    rider_id = rider.api("/riders/me")["id"]
    driver_id = driver.api("/drivers/me")["id"]
    another_id = another.api("/drivers/me")["id"]
    driver.api("/drivers/me/availability", {"available": False}, expected=204, method="PATCH")
    assert driver.api("/drivers/me")["available"] is False
    driver.api("/drivers/me/availability", {"available": True}, expected=204, method="PATCH")
    another.api(f"/locations/history/{driver_id}", expected=403)
    ride = rider.api("/rides", {"driverId": driver_id})
    assert ride["id"] in {item["id"] for item in rider.api(f"/rides/rider/{rider_id}")}
    assert ride["id"] in {item["id"] for item in driver.api(f"/rides/driver/{driver_id}")}
    live = os.getenv("SMOKE_WEBSOCKET") == "1"
    if live:
        import websocket

        for browser, origin in ((Browser(), ORIGIN), (rider, "http://localhost:9999")):
            try:
                browser.socket(csrf=False, origin=origin)
            except websocket.WebSocketBadStatusException as refused:
                assert refused.status_code in (401, 403)
            else:
                raise AssertionError("Invalid WebSocket handshake accepted")
        invalid = rider.socket(csrf=False)
        assert invalid.recv().startswith("ERROR")
        invalid.close()
        rider_socket = rider.socket()
        unrelated = another.socket()
        for socket in (rider_socket, unrelated):
            assert socket.recv().startswith("CONNECTED"), "STOMP CONNECT failed"
            socket.send("SUBSCRIBE\nid:ride\ndestination:/user/queue/driver-location\n\n\0")
        time.sleep(0.25)
        driver.api("/locations", {"driverId": driver_id, "latitude": 36, "longitude": 3}, expected=202)
        assert '"driverId":' + str(driver_id) in rider_socket.recv()
        assert driver.api(f"/locations/history/{driver_id}")
        unrelated.settimeout(1)
        try:
            unrelated.recv()
        except websocket.WebSocketTimeoutException:
            pass
        else:
            raise AssertionError("An unrelated driver received the private location")
        unrelated.close()
        print("Live WebSocket session, CSRF, origin and private delivery passed", flush=True)
    another.api(f"/rides/{ride['id']}/complete", {}, expected=403, method="PATCH")
    driver.api(f"/rides/{ride['id']}/complete", {}, method="PATCH")
    driver.api(f"/rides/{ride['id']}/complete", {}, expected=409, method="PATCH")

    if os.getenv("SMOKE_REFRESH_WAIT"):
        print("Waiting until the access token is due for renewal", flush=True)
        time.sleep(int(os.environ["SMOKE_REFRESH_WAIT"]))
        with concurrent.futures.ThreadPoolExecutor(max_workers=8) as pool:
            assert all(result["role"] == "DRIVER" for result in pool.map(lambda _: driver.api("/me"), range(8)))
        print("Concurrent active-session refresh passed on one app instance")

    if live:
        driver_socket = driver.socket()
        assert driver_socket.recv().startswith("CONNECTED")
        # Keep the rider entitled to updates on an active ride through invalidation.
        rider.api("/rides", {"driverId": another_id})
        another_socket = another.socket()
        assert another_socket.recv().startswith("CONNECTED")
        another_socket.send("SUBSCRIBE\nid:driver\ndestination:/user/queue/driver-location\n\n\0")
        time.sleep(0.25)

    csrf = driver.api("/csrf")
    body = urlencode({csrf["parameterName"]: csrf["token"]}).encode()
    with driver.call("/logout", body, {"Content-Type": "application/x-www-form-urlencoded"}) as result:
        assert result.url.rstrip("/") == ORIGIN
    driver.api("/me", expected=401)
    if live:
        assert driver_socket.recv() == "", "RP logout did not close the driver socket"
    request(REALM + "/users/" + rider_subject + "/logout", "POST", token=bootstrap())
    rider.api("/me", expected=401)
    if live:
        another.api("/locations", {"driverId": another_id, "latitude": 35, "longitude": 4}, expected=202)
        assert '"driverId":' + str(another_id) in another_socket.recv()
        assert rider_socket.recv() == "", "Invalidated rider socket received a frame or stayed open"
        another_socket.close()
        print("RP logout and back-channel logout closed live sockets. Private delivery continued for the valid session.")
    assert another.api("/me")["role"] == "DRIVER"
    print("OIDC login, onboarding, CSRF, ride ownership, RP logout and back-channel logout passed")


if __name__ == "__main__":
    smoke()
