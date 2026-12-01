"""Compare the published OpenAPI contract with a generated OpenAPI document."""

import argparse
import json
import sys
from pathlib import Path

import yaml
from jsonschema import Draft202012Validator
from openapi_spec_validator import OpenAPIV31SpecValidator, validate
from openapi_spec_validator.validation.exceptions import OpenAPIValidationError


HTTP_METHODS = {"get", "put", "post", "delete", "options", "head", "patch", "trace"}
ANNOTATIONS = {"title", "description", "summary", "example", "examples", "$comment", "externalDocs"}
NAMED_SCHEMAS = {"properties", "patternProperties", "dependentSchemas", "$defs"}
ORDER_INSENSITIVE = {"required", "enum", "allOf", "anyOf", "oneOf"}


def ordered(items):
    return sorted(items, key=lambda item: json.dumps(item, sort_keys=True))


def resolve(document, value, seen):
    ref = value["$ref"]
    if not ref.startswith("#/") or ref in seen:
        raise ValueError(f"unsupported or circular OpenAPI reference: {ref}")
    if set(value) - {"$ref"} - ANNOTATIONS:
        raise ValueError(f"unsupported contract constraints next to reference: {ref}")
    target = document
    try:
        for token in ref[2:].split("/"):
            target = target[token.replace("~1", "/").replace("~0", "~")]
    except (KeyError, TypeError) as error:
        raise ValueError(f"unresolved OpenAPI reference: {ref}") from error
    return target, seen + (ref,)


def dereference(document, value):
    seen = ()
    while isinstance(value, dict) and "$ref" in value:
        value, seen = resolve(document, value, seen)
    return value


def schema(document, value, seen=()):
    if not isinstance(value, dict):
        return value
    if "$ref" in value:
        target, seen = resolve(document, value, seen)
        return schema(document, target, seen)
    result = {}
    for key, item in value.items():
        if key in ANNOTATIONS:
            continue
        if key in ("const", "default"):
            result[key] = item
        elif key in NAMED_SCHEMAS:
            result[key] = {name: schema(document, subschema, seen) for name, subschema in item.items()}
        elif key == "type":
            result[key] = ordered(item) if isinstance(item, list) else [item]
        elif isinstance(item, list):
            values = item if key == "enum" else [schema(document, child, seen) for child in item]
            result[key] = ordered(values) if key in ORDER_INSENSITIVE else values
        else:
            result[key] = schema(document, item, seen)
    return result


def content(document, value):
    return {
        media_type: schema(document, media.get("schema"))
        for media_type, media in value.items()
    }


def parameter(document, value, location):
    style = value.get("style", "simple" if location in {"path", "header"} else "form")
    return {
        "required": value.get("required", False),
        "style": style,
        "explode": value.get("explode", style == "form"),
        "allowEmptyValue": value.get("allowEmptyValue", False),
        "allowReserved": value.get("allowReserved", False),
        "schema": schema(document, value.get("schema")),
        "content": content(document, value.get("content", {})),
    }


def parameters(document, values):
    result = {}
    for item in values:
        value = dereference(document, item)
        location, name = value["in"], value["name"]
        if location == "header":
            name = name.lower()
        identifier = f"{location}:{name}"
        if identifier in result:
            raise ValueError(f"duplicate parameter: {identifier}")
        result[identifier] = parameter(document, value, location)
    return result


def security(document, values):
    schemes = document.get("components", {}).get("securitySchemes", {})
    alternatives = []
    for alternative in values:
        requirements = []
        for name, scopes in alternative.items():
            scheme = dereference(document, schemes[name])
            signature = {key: value for key, value in scheme.items() if key not in ANNOTATIONS}
            if scheme.get("in") == "header" and "name" in signature:
                signature["name"] = signature["name"].lower()
            requirements.append({"scheme": signature, "scopes": sorted(scopes)})
        alternatives.append(ordered(requirements))
    return [] if alternatives == [[]] else ordered(alternatives)


def operation(document, path_item, item):
    request = dereference(document, item.get("requestBody", {}))
    responses = {}
    for status, value in item["responses"].items():
        response = dereference(document, value)
        responses[str(status)] = {
            "content": content(document, response.get("content", {})),
            "headers": {
                name.lower(): parameter(document, dereference(document, header), "header")
                for name, header in response.get("headers", {}).items()
            },
        }
    return {
        "parameters": parameters(document, path_item.get("parameters", []))
        | parameters(document, item.get("parameters", [])),
        "request": {
            "required": request.get("required", False),
            "content": content(document, request.get("content", {})),
        },
        "responses": responses,
        "security": security(document, item.get("security", document.get("security", []))),
    }


def public_operations(document, paths):
    result = {}
    for path, value in document["paths"].items():
        if path not in paths and path != "/api/v1" and not path.startswith("/api/v1/"):
            continue
        path_item = dereference(document, value)
        for method, item in path_item.items():
            if method in HTTP_METHODS:
                result[f"{method.upper()} {path}"] = operation(document, path_item, item)
    return result


def differences(expected, generated, location=""):
    for key in sorted(expected.keys() | generated.keys()):
        path = f"{location} / {key}" if location else key
        if key not in generated:
            yield f"{path}: missing from generated contract"
        elif key not in expected:
            yield f"{path}: only in generated contract"
        elif isinstance(expected[key], dict) and isinstance(generated[key], dict):
            yield from differences(expected[key], generated[key], path)
        elif expected[key] != generated[key]:
            yield f"{path}: expected {expected[key]!r}, generated {generated[key]!r}"


def compare(expected, generated, *, operations=None):
    paths = expected["paths"]
    expected_ops = public_operations(expected, paths)
    generated_ops = public_operations(generated, paths)
    if operations is not None:
        selected = set(operations)
        unknown = selected - expected_ops.keys()
        if unknown:
            raise ValueError("operation not in the published contract: " + ", ".join(sorted(unknown)))
        expected_ops = {key: expected_ops[key] for key in selected}
        generated_ops = {key: generated_ops[key] for key in selected if key in generated_ops}
    return list(differences(expected_ops, generated_ops))


def check_local_references(value):
    if isinstance(value, dict):
        ref = value.get("$ref")
        if isinstance(ref, str) and not ref.startswith("#/"):
            raise ValueError(f"expected a local OpenAPI reference: {ref}")
        for child in value.values():
            check_local_references(child)
    elif isinstance(value, list):
        for child in value:
            check_local_references(child)


def validate_problem_response(document, method, path, status, body):
    label = f"{method.upper()} {path} {status} live problem response"
    operation = dereference(document, document["paths"][path])[method.lower()]
    response = operation["responses"].get(status)
    if response is None:
        raise ValueError(f"{label}: missing response in the generated contract")
    content = dereference(document, response).get("content", {})
    media = content.get("application/problem+json", {})
    if "schema" not in media:
        raise ValueError(f"{label}: missing application/problem+json schema in the generated contract")
    validator = Draft202012Validator(schema(document, media["schema"]))
    errors = [error.message for error in validator.iter_errors(body)]
    if errors:
        raise ValueError(f"{label}: " + ", ".join(errors))
    if body["status"] != int(status):
        raise ValueError(f"{label}: expected status {status}, got {body['status']}")


def validate_problem_examples(document):
    for path, item in document["paths"].items():
        for method, operation_item in dereference(document, item).items():
            if method not in HTTP_METHODS:
                continue
            for status, response in operation_item["responses"].items():
                media = dereference(document, response).get("content", {}).get("application/problem+json")
                if not media or not ("example" in media or media.get("examples")):
                    continue
                validator = Draft202012Validator(schema(document, media["schema"]))
                examples = {"inline": media["example"]} if "example" in media else {
                    name: dereference(document, example)["value"]
                    for name, example in media["examples"].items()
                }
                for name, example in examples.items():
                    label = f"{method.upper()} {path} {status} problem example {name}"
                    error = next(validator.iter_errors(example), None)
                    if error:
                        raise ValueError(f"{label}: {error.message}")
                    code = str(status)
                    if code.isdigit() and example["status"] != int(code):
                        raise ValueError(f"{label}: expected status {status}, got {example['status']}")


def load_contract(path):
    document = yaml.safe_load(path.read_text(encoding="utf-8"))
    if not isinstance(document, dict) or not str(document.get("openapi", "")).startswith("3.1."):
        raise ValueError(f"{path}: expected an OpenAPI 3.1 document")
    check_local_references(document)
    try:
        validate(document, cls=OpenAPIV31SpecValidator)
    except OpenAPIValidationError as error:
        location = "/".join(map(str, error.path)) or "document root"
        raise ValueError(f"{path}: invalid OpenAPI at {location}: {error.message}") from error
    validate_problem_examples(document)
    return document


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("expected", type=Path)
    parser.add_argument("generated", type=Path)
    parser.add_argument(
        "--operation",
        action="append",
        metavar='"METHOD /path"',
        help="check one published operation for local diagnosis; repeat to select several",
    )
    parser.add_argument(
        "--problem-response",
        nargs=4,
        metavar=("METHOD", "PATH", "STATUS", "BODY_JSON"),
        help="validate an HTTP problem response body against the generated operation schema",
    )
    args = parser.parse_args()
    try:
        expected = load_contract(args.expected)
        generated = load_contract(args.generated)
        if args.problem_response:
            method, path, status, capture = args.problem_response
            body = json.loads(Path(capture).read_text(encoding="utf-8"))
            validate_problem_response(generated, method, path, status, body)
        changes = compare(expected, generated, operations=args.operation)
    except (OSError, ValueError, KeyError, TypeError, yaml.YAMLError) as error:
        print(f"Cannot compare OpenAPI documents: {error}", file=sys.stderr)
        return 2
    if changes:
        print("OpenAPI drift detected:", *changes, sep="\n", file=sys.stderr)
        return 1
    print("OpenAPI public operations match.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
