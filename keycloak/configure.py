"""Reconcile QuickRide's Keycloak configuration using the local bootstrap identity."""
import json
import os
from pathlib import Path
from urllib.error import HTTPError
from urllib.parse import urlencode
from urllib.request import Request, urlopen

BASE = os.getenv("KC_ADMIN_BASE", "http://keycloak:8080")
CONFIG = json.loads(Path(__file__).with_name("realm.json").read_text())
REALM = "/admin/realms/ridehailing"


def request(path, method="GET", payload=None, token=None, form=False, accepted=()):
    headers = {}
    if token:
        headers["Authorization"] = "Bearer " + token
    body = None
    if payload is not None:
        headers["Content-Type"] = "application/x-www-form-urlencoded" if form else "application/json"
        body = (urlencode(payload) if form else json.dumps(payload)).encode()
    try:
        with urlopen(Request(BASE + path, body, headers, method=method), timeout=15) as response:
            data = response.read()
            return json.loads(data) if data else None
    except HTTPError as error:
        if error.code in accepted:
            return None
        raise RuntimeError(f"{method} {path.split('?')[0]} failed with HTTP {error.code}") from None


def setup():
    token = request("/realms/master/protocol/openid-connect/token", "POST", {
        "client_id": "admin-cli", "grant_type": "password", "username": "bootstrap",
        "password": os.environ["KC_ADMIN_PASSWORD"],
    }, form=True)["access_token"]

    def admin(path, method="GET", data=None, accepted=()):
        return request(REALM + path, method, data, token, accepted=accepted)

    settings = {key: val for key, val in CONFIG.items() if key not in ("clients", "roles", "clientScopes")}
    settings["verifyEmail"] = os.getenv("VERIFY_EMAIL", "true").lower() == "true"
    if os.getenv("SMTP_HOST"):
        settings["smtpServer"] = {
            "host": os.environ["SMTP_HOST"], "from": os.environ["SMTP_FROM"],
            "starttls": "true", "auth": str(bool(os.getenv("SMTP_USER"))).lower(),
            "user": os.getenv("SMTP_USER", ""), "password": os.getenv("SMTP_PASSWORD", ""),
        }
    if admin("", accepted=(404,)) is None:
        request("/admin/realms", "POST", settings, token)
    admin("", "PUT", settings)
    for role in CONFIG["roles"]["realm"]:
        if admin("/roles/" + role["name"], accepted=(404,)) is None:
            admin("/roles", "POST", role)
    managed_roles = [admin("/roles/" + role["name"]) for role in CONFIG["roles"]["realm"]]
    scope_config = CONFIG["clientScopes"][0]
    scope = next((item for item in admin("/client-scopes") if item["name"] == scope_config["name"]), None)
    if scope is None:
        admin("/client-scopes", "POST", scope_config)
        scope = next(item for item in admin("/client-scopes") if item["name"] == scope_config["name"])
    scope_path = "/client-scopes/" + scope["id"]
    for mapper in scope_config["protocolMappers"]:
        current = next((item for item in admin(scope_path + "/protocol-mappers/models")
                        if item["name"] == mapper["name"]), None)
        if current:
            admin(scope_path + "/protocol-mappers/models/" + current["id"], "PUT", mapper | {"id": current["id"]})
        else:
            admin(scope_path + "/protocol-mappers/models", "POST", mapper)
    admin(scope_path + "/scope-mappings/realm", "POST", managed_roles)
    clients = {}
    for config in CONFIG["clients"]:
        name = config["clientId"]
        current = admin("/clients?" + urlencode({"clientId": name}))
        secret = os.environ["BFF_SECRET" if name.endswith("-bff") else "PROVISIONING_SECRET"]
        if current:
            path = "/clients/" + current[0]["id"]
            admin(path, "PUT", config | {"secret": secret,
                "attributes": current[0].get("attributes", {}) | config["attributes"]})
        else:
            admin("/clients", "POST", config | {"secret": secret})
            path = "/clients/" + admin("/clients?" + urlencode({"clientId": name}))[0]["id"]
        clients[name] = path
        defaults = {"quickride-roles", "profile", "email"} if name.endswith("-bff") else set()
        for item in admin("/client-scopes"):
            for association in ("default-client-scopes", "optional-client-scopes"):
                existing = {entry["id"] for entry in admin(f"{path}/{association}")}
                if association == "default-client-scopes" and item["name"] in defaults:
                    if item["id"] not in existing:
                        admin(f"{path}/{association}/{item['id']}", "PUT")
                elif item["id"] in existing:
                    admin(f"{path}/{association}/{item['id']}", "DELETE")

    provisioning = clients["ridehailing-provisioning"]
    service_user = admin(provisioning + "/service-account-user")["id"]
    permission_client = admin("/clients?clientId=admin-permissions")[0]["id"]
    authz = f"/clients/{permission_client}/authz/resource-server"

    def upsert(kind, name, data):
        endpoint = f"{authz}/{kind}"
        current = admin(endpoint + "/search?" + urlencode({"name": name}), accepted=(404,))
        if current:
            admin(endpoint + "/" + data["type"] + "/" + current["id"], "PUT", data | {"id": current["id"]})
            return current["id"]
        admin(endpoint + "/" + data["type"], "POST", data | {"name": name})
        return admin(endpoint + "/search?" + urlencode({"name": name}))["id"]

    name = "QuickRide provisioning principal"
    policy = upsert("policy", name, {"name": name, "type": "user", "users": [service_user]})
    for name, resource, scopes, resources in (
        ("QuickRide user mapping", "Users", ["view", "map-roles"], []),
        ("QuickRide application roles", "Roles", ["map-role"], [role["id"] for role in managed_roles]),
    ):
        upsert("permission", name, {"name": name, "type": "scope", "resourceType": resource,
                                     "scopes": scopes, "resources": resources, "policies": [policy]})
    print("QuickRide realm configuration reconciled")


if __name__ == "__main__":
    setup()
