#!/usr/bin/env python3
"""The mail of the identity provider, as a person meets it: sign up, get the code, verify the address, forget the
password. Used by compose-smoke.sh mail, on an instance made for the test, with Mailpit as the mail server.

    mail-check.py <issuer> <client id> <Mailpit url>

The issuer is reached on 127.0.0.1 with its own Host header, so *.localhost needs no resolver. Prints no address.
"""
import http.client
import json
import re
import sys
import time
import urllib.parse
import urllib.request
from html import unescape

issuer, client_id, mailbox = sys.argv[1:4]
host = urllib.parse.urlsplit(issuer).netloc
port = urllib.parse.urlsplit(issuer).port or 80
cookies = {}
EMAIL, PASSWORD = "new.person@example.org", "Smoke-1-Smoke-1"


def fetch(url, form=None):
    """One page, after its redirects inside the issuer: (final url, status, body)."""
    for _ in range(12):
        parts = urllib.parse.urlsplit(urllib.parse.urljoin(issuer + "/ui/login/", url))
        if parts.netloc != host:
            return urllib.parse.urlunsplit(parts), 302, ""
        connection = http.client.HTTPConnection("127.0.0.1", port, timeout=30)
        headers = {"Host": host, "Cookie": "; ".join(f"{k}={v}" for k, v in cookies.items())}
        body = None
        if form is not None:
            body = urllib.parse.urlencode(form)
            headers |= {"Content-Type": "application/x-www-form-urlencoded", "Origin": issuer, "Referer": issuer + "/"}
        target = parts.path + ("?" + parts.query if parts.query else "")
        connection.request("POST" if body is not None else "GET", target, body, headers)
        answer = connection.getresponse()
        text = answer.read().decode()
        for name, value in answer.getheaders():
            if name.lower() == "set-cookie":
                key, _, rest = value.partition("=")
                cookies[key] = rest.split(";")[0]
        if answer.status not in (301, 302, 303, 307):
            return urllib.parse.urlunsplit(parts), answer.status, text
        url, form = urllib.parse.urljoin(urllib.parse.urlunsplit(parts), answer.getheader("Location")), None
    raise SystemExit("mail-check: too many redirects")


def fields(page):
    """The hidden and prefilled inputs of the page."""
    found = {}
    for tag in re.findall(r"<input[^>]*>", page):
        name = re.search(r'name="([^"]*)"', tag)
        value = re.search(r'value="([^"]*)"', tag)
        if name and 'type="checkbox"' not in tag:
            found[name[1]] = unescape(value[1]) if value else ""
    return found


def expect(what, ok, page=""):
    if not ok:
        errors = re.findall(r'class="[^"]*error[^"]*"[^>]*>\s*([^<]+)', page)
        raise SystemExit(f"mail-check FAIL: {what} {errors[:3]}")
    print(f"  ok   {what}", flush=True)


def mail(count):
    """The text of the newest message once there are [count]."""
    for _ in range(60):
        messages = json.load(urllib.request.urlopen(mailbox + "/api/v1/messages"))["messages"]
        if len(messages) >= count:
            return json.load(urllib.request.urlopen(f"{mailbox}/api/v1/message/{messages[0]['ID']}"))
        time.sleep(1)
    raise SystemExit(f"mail-check FAIL: message {count} did not arrive in 60 seconds")


def link(message):
    links = re.findall(r'href="([^"]+)"', message["HTML"])
    expect("the link goes to the issuer", bool(links) and links[0].startswith(issuer))
    return unescape(links[0])


query = urllib.parse.urlencode({
    "client_id": client_id, "redirect_uri": "dev.averyn.app:/oauth2redirect", "response_type": "code",
    "scope": "openid", "code_challenge": "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM", "code_challenge_method": "S256",
})
url, status, page = fetch(f"{issuer}/oauth/v2/authorize?{query}")
expect("the sign-in page opens", status == 200 and "loginName" in page, page)
sign_in = fields(page)

url, status, page = fetch("loginname", sign_in | {"loginName": "", "register": "true"})
expect("the sign-up form opens", status == 200 and 'name="email"' in page, page)
person = {"email": EMAIL, "firstname": "New", "lastname": "Person", "username": EMAIL, "language": "en",
          "register-password": PASSWORD, "register-password-confirmation": PASSWORD, "terms-confirm": "true"}
url, status, page = fetch("register", fields(page) | person)
expect("the sign-up is accepted", status == 200 and "register-password" not in page, page)
message = mail(1)
expect("the code comes by mail, with no one asking for it", EMAIL == message["To"][0]["Address"])
code = re.search(r"[Cc]ode[^A-Z0-9]*([A-Z0-9]{6})", message["Text"])
url, status, page = fetch("user/init", fields(page) | {"code": code[1], "resend": "false"})
expect("the code verifies the address", "Email verified" in page, page)

cookies.clear()  # another browser, some days later
url, status, page = fetch(f"{issuer}/oauth/v2/authorize?{query}")
url, status, page = fetch("loginname", fields(page) | {"loginName": EMAIL})
forgot = re.search(r'href="([^"]*password/reset[^"]*)"', page)
expect("the password page offers the reset", bool(forgot), page)
fetch(unescape(forgot[1]))
message = mail(2)
url, status, page = fetch(link(message))
expect("the link of the mail opens the new password", 'name="password"' in page, page)
new = "Another-2-Another-2"
url, status, page = fetch("password/init", fields(page) | {"password": new, "passwordconfirm": new, "resend": "false"})
expect("the new password is accepted", status == 200 and 'name="password"' not in page, page)

cookies.clear()
url, status, page = fetch(f"{issuer}/oauth/v2/authorize?{query}")
url, status, page = fetch("loginname", fields(page) | {"loginName": EMAIL})
url, status, page = fetch("password", fields(page) | {"password": new})
if "mfa/prompt" in page:  # the offer of a second factor, declined
    url, status, page = fetch("mfa/prompt", fields(page) | {"skip": "true"})
done = re.search(r'action="([^"]*/oauth/v2/authorize/callback[^"]*)"', page)  # an app gets a page, not a redirect
expect("the new password signs in", bool(done), page)
url, status, page = fetch(unescape(done[1]))
expect("and leads back to the app", url.startswith("dev.averyn.app:/oauth2redirect") and "code=" in url)
