"""Verify effective permissions using an isolated realm installation."""
import os

from uuid import uuid4

from configure import REALM, request

TOKEN = "/realms/ridehailing/protocol/openid-connect/token"


def main():
    credentials = {
        "grant_type": "client_credentials",
        "client_id": "ridehailing-provisioning",
        "client_secret": os.environ["PROVISIONING_SECRET"],
    }
    service = request(TOKEN, "POST", credentials, form=True)["access_token"]
    assert request(TOKEN, "POST", credentials | {"client_secret": "incorrect"}, form=True, accepted=(401,)) is None
    assert request(REALM + "/clients", token=service, accepted=(403,)) is None
    assert request(REALM + "/roles", "POST", {"name": "permission-check-forbidden"},
                   token=service, accepted=(403,)) is None
    bootstrap = request("/realms/master/protocol/openid-connect/token", "POST", {
        "client_id": "admin-cli", "grant_type": "password", "username": "bootstrap",
        "password": os.environ["KC_ADMIN_PASSWORD"],
    }, form=True)["access_token"]
    username = "quickride-permission-test-" + uuid4().hex
    request(REALM + "/users", "POST", {"username": username, "enabled": True}, token=bootstrap)
    fixture = request(REALM + "/users?exact=true&username=" + username, token=bootstrap)[0]["id"]
    mappings = REALM + "/users/" + fixture + "/role-mappings/realm"
    allowed = request(mappings + "/available", token=service)
    assert {role["name"] for role in allowed} == {"DRIVER", "RIDER"}, "Unexpected assignable roles"
    rider = next(role for role in allowed if role["name"] == "RIDER")
    request(mappings, "POST", [rider], token=service)
    assert any(role["name"] == "RIDER" for role in request(mappings, token=service))
    request(REALM + "/users/" + fixture, "PUT", {"enabled": False}, token=service, accepted=(403,))
    assert request(REALM + "/users/" + fixture, token=bootstrap)["enabled"] is True
    print("Restricted provisioning credential checks passed")


if __name__ == "__main__":
    main()
