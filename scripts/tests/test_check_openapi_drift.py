"""Verify the client-visible comparisons requested by ADR-0012 (NFR-DOC-1)."""

from copy import deepcopy
import json
from pathlib import Path
import sys
from tempfile import TemporaryDirectory
import unittest

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "scripts"))

from check_openapi_drift import compare, load_contract, validate_problem_response  # noqa: E402


class OpenApiDriftTest(unittest.TestCase):
    def setUp(self):
        self.expected = load_contract(ROOT / "docs" / "openapi.yaml")
        self.generated = deepcopy(self.expected)

    def test_live_problem_response_must_match_the_operation_schema_and_status(self):
        path = "/api/v1/admin/reconciliation"
        error = {
            "type": "/problems/admin-token-invalid",
            "title": "Invalid admin token",
            "status": 401,
            "detail": "A valid admin token is required.",
            "code": "ADMIN_TOKEN_INVALID",
        }
        validate_problem_response(self.generated, "get", path, "401", error)

        with self.assertRaisesRegex(ValueError, "401 live problem response.*code"):
            validate_problem_response(
                self.generated, "get", path, "401", {k: v for k, v in error.items() if k != "code"}
            )

        with self.assertRaisesRegex(ValueError, "expected status 401"):
            validate_problem_response(self.generated, "get", path, "401", {**error, "status": 403})

    def test_live_problem_response_identifies_missing_generated_metadata(self):
        path = "/api/v1/admin/reconciliation"
        responses = self.generated["paths"][path]["get"]["responses"]
        responses["401"] = {"description": "Unauthorized"}
        with self.assertRaisesRegex(ValueError, "401 live problem response.*application/problem"):
            validate_problem_response(self.generated, "get", path, "401", {})

        del responses["401"]
        with self.assertRaisesRegex(ValueError, "401 live problem response.*missing response"):
            validate_problem_response(self.generated, "get", path, "401", {})

    def test_ignores_reference_names_documentation_and_order(self):
        transfer = self.generated["paths"]["/api/v1/transfers"]["post"]
        transfer["summary"] = "Generated documentation"
        self.generated["paths"]["/actuator/info"] = {
            "get": {"responses": {"200": {"description": "Internal"}}}
        }
        components = self.generated["components"]
        key = components["parameters"].pop("IdempotencyKey")
        key["name"] = "IDEMPOTENCY-KEY"
        for path_item in self.generated["paths"].values():
            for item in path_item.values():
                if not isinstance(item, dict):
                    continue
                for index, value in enumerate(item.get("parameters", [])):
                    if value.get("$ref") == "#/components/parameters/IdempotencyKey":
                        item["parameters"][index] = deepcopy(key)
        schemas = components["schemas"]
        schemas["TransferRequest"]["required"].reverse()
        schemas["TransferRequest"]["properties"]["description"]["description"] = "A note"
        self.assertEqual(compare(self.expected, self.generated), [])

    def test_detects_optional_transfer_key_and_lower_amount_limit(self):
        components = self.generated["components"]
        components["parameters"]["IdempotencyKey"]["required"] = False
        components["schemas"]["AmountMinor"]["maximum"] = 100_000

        drift = "\n".join(compare(self.expected, self.generated))
        self.assertIn("POST /api/v1/transfers / parameters / header:idempotency-key / required", drift)
        self.assertIn("POST /api/v1/transfers / request / content / application/json", drift)
        self.assertIn("amountMinor / maximum", drift)

    def test_detects_security_response_media_type_and_replay_header_drift(self):
        paths = self.generated["paths"]
        paths["/api/v1/admin/reconciliation"]["get"]["security"] = []
        paths["/api/v1/transfers"]["post"]["responses"]["201"] = {
            "headers": {},
            "content": {"text/plain": {"schema": {"type": "string"}}},
        }

        drift = "\n".join(compare(self.expected, self.generated))
        self.assertIn("GET /api/v1/admin/reconciliation / security", drift)
        self.assertIn("POST /api/v1/transfers / responses / 201 / headers / idempotent-replayed", drift)
        self.assertIn("POST /api/v1/transfers / responses / 201 / content / text/plain", drift)

    def test_detects_missing_and_undocumented_public_operations(self):
        paths = self.generated["paths"]
        del paths["/actuator/health"]
        paths["/api/v1/transfers"]["get"] = {"responses": {"200": {"description": "OK"}}}

        self.assertEqual(
            compare(self.expected, self.generated),
            [
                "GET /actuator/health: missing from generated contract",
                "GET /api/v1/transfers: only in generated contract",
            ],
        )

    def test_scoped_check_still_reports_a_missing_selected_operation(self):
        del self.generated["paths"]["/actuator/health"]
        del self.generated["paths"]["/api/v1/transfers"]
        self.assertEqual(
            compare(
                self.expected,
                self.generated,
                operations=["GET /actuator/health"],
            ),
            ["GET /actuator/health: missing from generated contract"],
        )

    def test_scoped_check_rejects_an_unpublished_operation(self):
        with self.assertRaisesRegex(ValueError, "operation not in the published contract"):
            compare(self.expected, self.generated, operations=["GET /wrong-route"])

    def test_detects_changes_to_a_field_named_description(self):
        description = self.generated["components"]["schemas"]["TransferRequest"]["properties"][
            "description"
        ]
        description["maxLength"] = 10
        self.assertIn(
            "properties / description / maxLength",
            "\n".join(compare(self.expected, self.generated)),
        )

    def test_unresolved_reference_fails_instead_of_skipping_the_operation(self):
        transfer = self.generated["paths"]["/api/v1/transfers"]["post"]
        transfer["requestBody"] = {"$ref": "#/components/requestBodies/NotFound"}
        with self.assertRaisesRegex(ValueError, "unresolved OpenAPI reference"):
            compare(self.expected, self.generated)

    def test_rejects_document_without_required_openapi_info(self):
        with TemporaryDirectory() as folder:
            contract = Path(folder) / "invalid.yaml"
            contract.write_text("openapi: 3.1.0\npaths: {}\n", encoding="utf-8")
            with self.assertRaisesRegex(ValueError, "invalid OpenAPI.*info"):
                load_contract(contract)

    def test_rejects_a_problem_example_with_the_wrong_status(self):
        self.generated["components"]["examples"]["VALIDATION_FAILED"]["value"]["status"] = 422
        with TemporaryDirectory() as folder:
            contract = Path(folder) / "wrong-status.json"
            contract.write_text(json.dumps(self.generated), encoding="utf-8")
            with self.assertRaisesRegex(ValueError, "problem example.*expected status 400"):
                load_contract(contract)

    def test_rejects_a_validation_example_without_errors(self):
        del self.generated["components"]["examples"]["VALIDATION_FAILED"]["value"]["errors"]
        with TemporaryDirectory() as folder:
            contract = Path(folder) / "missing-errors.json"
            contract.write_text(json.dumps(self.generated), encoding="utf-8")
            with self.assertRaisesRegex(ValueError, "problem example.*errors"):
                load_contract(contract)

    def test_rejects_external_references_before_validation(self):
        with TemporaryDirectory() as folder:
            contract = Path(folder) / "external-ref.yaml"
            contract.write_text(
                "openapi: 3.1.0\npaths:\n  /api/v1/items:\n"
                "    $ref: https://example.test/schema.yaml\n",
                encoding="utf-8",
            )
            with self.assertRaisesRegex(ValueError, "expected a local OpenAPI reference"):
                load_contract(contract)


if __name__ == "__main__":
    unittest.main()
