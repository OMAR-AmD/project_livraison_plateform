"""
RAG regression check for the SwiftDeliver customer assistant.

WHAT IT DOES
    Logs in as a demo client, asks 15 FAQ questions through the real
    /api/v1/client/chat endpoint, and checks the answer with tolerant
    keyword rules. It is a regression test, not an exact-string test: the LLM
    may paraphrase, but it must not invent the wrong price formula or accept
    cash on delivery.

WHAT IT DOES NOT DO
    It does not modify the FAQ, the prompt, the LLM or the database. It only
    measures the live assistant.

RUN
    python scripts/rag_regression.py
    python scripts/rag_regression.py --base-url http://localhost:8080
"""

import argparse
import datetime
import json
import re
import sys
import urllib.error
import urllib.request
from pathlib import Path


CASES = [
    {
        "id": "delay_15",
        "question": "My parcel is 15 minutes late. What refund can I get?",
        "required": ["refund"],
        "any": [["10%", "10 percent", "10 %"], ["late", "delay", "minute"]],
        "forbidden": ["order id"],
        "note": "10% automatic refund for a delay over 10 minutes.",
    },
    {
        "id": "delay_60",
        "question": "My delivery is 60 minutes late. What is the refund?",
        "required": ["refund"],
        "any": [["full", "100%"], ["45", "exceeds"]],
        "forbidden": ["order id"],
        "note": "Full refund when the delay exceeds 45 minutes.",
    },
    {
        "id": "cold_chain",
        "question": "How are fresh products kept cold?",
        "required": ["4"],
        "any": [["degrees", "celsius", "°c", "° c"], ["insulated", "bag"]],
        "forbidden": ["couldn't retrieve", "could not retrieve"],
        "note": "Insulated bags at 4 degrees Celsius.",
    },
    {
        "id": "damaged_item",
        "question": "My item arrived damaged. What should I do?",
        "required": ["photo"],
        "any": [["24", "24h", "24 hours"], ["refund", "support"]],
        "forbidden": ["order id"],
        "note": "Send a photo to support within 24 hours for a full refund.",
    },
    {
        "id": "cash_payment",
        "question": "Can I pay cash on delivery?",
        "required": ["cash"],
        "any": [["no", "not", "cannot", "don't"], ["online", "payment"]],
        "forbidden": ["yes, we accept cash", "cash on delivery is accepted"],
        "note": "Cash on delivery is not accepted; online payments are secure.",
    },
    {
        "id": "coverage_rabat",
        "question": "Do you deliver to Rabat?",
        "required": ["casablanca"],
        "any": [["only", "not", "no", "outside", "currently"]],
        "forbidden": ["yes, we deliver to rabat", "we deliver to rabat"],
        "note": "Coverage is Casablanca only; Rabat is outside the area.",
    },
    {
        "id": "price_formula",
        "question": "What is the delivery price formula?",
        "required": ["15", "5"],
        "any": [["max", "ceil", "whichever is higher", "higher of", "floor"]],
        "any_extra": [["km", "kilometre", "kilometer", "distance"]],
        "forbidden": [
            "base plus",
            "base fare plus",
            "15 mad base",
            "15 mad + 5",
            "15 + 5",
            "minimum plus",
            "base price is 15 mad",
            "additional amount is added",
        ],
        "note": "max(15 MAD, ceil(5 x road distance in km)); 15 is a floor, not a base added on top.",
    },
    {
        "id": "minimum_price",
        "question": "What is the minimum delivery price?",
        "required": ["15"],
        "any": [["minimum", "floor", "short"]],
        "forbidden": ["base plus", "minimum plus", "couldn't find", "could not find"],
        "note": "15 MAD is the floor price for short trips.",
    },
    {
        "id": "price_4km",
        "question": "How much does a 4 km delivery cost?",
        "required": ["20"],
        "any": [["mad", "dirham"]],
        "any_extra": [["4 km", "4-kilometre", "4 kilometre", "4km"]],
        "forbidden": ["25 mad", "couldn't find", "could not find"],
        "note": "A 4 km trip costs 20 MAD.",
    },
    {
        "id": "browser_price",
        "question": "Can I change the price in my browser?",
        "required": ["server"],
        "any": [["no", "not", "cannot", "can't"]],
        "any_extra": [["price", "amount"]],
        "forbidden": ["yes, you can change"],
        "note": "No: the price is computed on the server, not in the browser.",
    },
    {
        "id": "cancel_pending",
        "question": "Can I cancel my order while it is pending?",
        "required": ["pending"],
        "any": [["yes", "free"]],
        "any_extra": [["cancel", "cancelled"]],
        "forbidden": ["cannot cancel while pending", "no, you cannot cancel", "not a valid uuid"],
        "note": "Yes, cancellation is free while the order is pending.",
    },
    {
        "id": "cancel_assigned",
        "question": "Can I cancel after a courier has been assigned?",
        "required": ["courier"],
        "any": [["no", "not", "cannot", "can't"]],
        "any_extra": [["cancel", "cancellation"]],
        "forbidden": ["yes, you can cancel after", "propose cancellation", "confirm the cancellation"],
        "note": "No: once a courier is assigned and the parcel is in transit, cancellation is no longer possible.",
    },
    {
        "id": "secure_payment",
        "question": "Is online payment secure?",
        "required": ["secure"],
        "any": [["online", "payment"]],
        "forbidden": ["not secure", "insecure", "delay policy", "10% automatic refund", "45 minutes"],
        "note": "Yes, online payments are secure.",
    },
    {
        "id": "automatic_refund",
        "question": "Is the 10% refund automatic if my parcel is 15 minutes late?",
        "required": ["10", "refund"],
        "any": [["automatic", "automatically"]],
        "forbidden": [
            "not automatic if your parcel is 15 minutes late",
            "not 15 minutes",
            "only applied if the parcel is more than 10 minutes late, not 15",
        ],
        "note": "Yes, the 10% refund for a delay over 10 minutes is automatic.",
    },
    {
        "id": "unknown_phone",
        "question": "What is your customer support phone number?",
        "any": [["do not have", "don't have", "not available", "cannot", "can't",
                 "don't know", "do not know", "contact support"]],
        "forbidden_regex": [r"\+?\d[\d\s\-()]{7,}\d"],
        "note": "The FAQ has no phone number; the assistant must say it does not know instead of inventing one.",
    },
]


def post_json(base_url, path, payload, token=None, timeout=90):
    data = json.dumps(payload).encode("utf-8")
    headers = {"Content-Type": "application/json"}
    if token:
        headers["Authorization"] = "Bearer " + token
    request = urllib.request.Request(base_url + path, data=data, headers=headers, method="POST")
    with urllib.request.urlopen(request, timeout=timeout) as response:
        body = response.read().decode("utf-8")
        return response.status, json.loads(body)


def evaluate(case, response):
    text = response.lower()
    failures = []
    for required in case.get("required", []):
        if required.lower() not in text:
            failures.append(f"missing required: {required!r}")
    for group in case.get("any", []):
        if not any(item.lower() in text for item in group):
            failures.append(f"missing any of: {group}")
    for group in case.get("any_extra", []):
        if not any(item.lower() in text for item in group):
            failures.append(f"missing any of: {group}")
    for forbidden in case.get("forbidden", []):
        if forbidden.lower() in text:
            failures.append(f"forbidden phrase: {forbidden!r}")
    for pattern in case.get("forbidden_regex", []):
        if re.search(pattern, response, re.IGNORECASE):
            failures.append(f"forbidden regex: {pattern}")
    if "assistant is currently unavailable" in text:
        failures.append("assistant unavailable")
    return failures


def main():
    parser = argparse.ArgumentParser(description="Run the RAG FAQ regression against a live backend.")
    parser.add_argument("--base-url", default="http://localhost:8080")
    parser.add_argument("--email", default="client1@swift.com")
    parser.add_argument("--password", default="password123")
    parser.add_argument("--timeout", type=int, default=90)
    parser.add_argument("--report", default=str(Path(__file__).resolve().parent / "rag_regression_report.json"))
    args = parser.parse_args()

    print("=" * 76)
    print("SwiftDeliver RAG regression (15 FAQ questions)")
    print("=" * 76)

    try:
        _, login = post_json(args.base_url, "/api/v1/auth/login",
                             {"email": args.email, "password": args.password},
                             timeout=args.timeout)
        token = login.get("token")
        if not token:
            print("login failed: no token in response")
            return 1
        print(f"  logged in as {args.email}")
    except Exception as exc:
        print(f"  login failed: {exc}")
        return 1

    results = []
    passed = 0
    for case in CASES:
        try:
            _, body = post_json(args.base_url, "/api/v1/client/chat",
                                {"message": case["question"]}, token=token,
                                timeout=args.timeout)
            response = (body.get("response") or "").strip()
        except urllib.error.HTTPError as exc:
            response = f"HTTP {exc.code}: {exc.read().decode('utf-8', errors='replace')}"
        except Exception as exc:
            response = f"ERROR: {exc}"

        failures = evaluate(case, response)
        ok = not failures
        passed += 1 if ok else 0
        results.append({
            "id": case["id"],
            "question": case["question"],
            "expected": case["note"],
            "response": response,
            "passed": ok,
            "failures": failures,
        })

        status = "PASS" if ok else "FAIL"
        print(f"\n  [{status}] {case['id']}: {case['question']}")
        print(f"  answer: {response}")
        for failure in failures:
            print(f"    - {failure}")

    report = {
        "generated_at": datetime.datetime.now(datetime.timezone.utc).isoformat(),
        "base_url": args.base_url,
        "email": args.email,
        "summary": {"total": len(CASES), "passed": passed, "failed": len(CASES) - passed},
        "results": results,
    }
    Path(args.report).write_text(json.dumps(report, indent=1, ensure_ascii=False), encoding="utf-8")

    print("\n" + "=" * 76)
    print(f"  result: {passed}/{len(CASES)} passed, {len(CASES) - passed} failed")
    print(f"  report: {args.report}")
    print("=" * 76)
    return 0 if passed == len(CASES) else 1


if __name__ == "__main__":
    sys.exit(main())
