import copy
import json
import re
from pathlib import Path
from .errors import ValidationError


class Workflow:
    """One descriptor owns the version; wire implementation IDs are derived, never duplicated."""
    def __init__(self, descriptor):
        self.descriptor = copy.deepcopy(descriptor)
        self.name, self.version = descriptor["name"], descriptor["version"]
        if not isinstance(self.name,str) or not re.fullmatch(r"[a-zA-Z0-9_.-]{1,120}",self.name) or not isinstance(self.version,str) or not re.fullmatch(r"[a-zA-Z0-9_.+-]{1,200}",self.version):
            raise ValidationError("INVALID_WORKFLOW", "Workflow name and version are required")
        nodes, ends=descriptor.get("nodes",{}),descriptor.get("ends",[])
        if not nodes or descriptor.get("start") not in nodes or not ends or set(nodes)&set(ends):
            raise ValidationError("INVALID_WORKFLOW","Valid start, nodes and terminal outcomes are required")
        for node in nodes.values():
            if not re.fullmatch(r"[a-zA-Z0-9_.-]+",node.get("implementation","")) or not node.get("outcomes"):
                raise ValidationError("INVALID_STEP","Step implementation is an unversioned configured key")
            if any(target not in nodes and target not in ends for target in node["outcomes"].values()):
                raise ValidationError("INVALID_ROUTE","Route destination is not defined")

    @classmethod
    def load(cls, path):
        return cls(json.loads(Path(path).read_text(encoding="utf-8")))

    def implementation(self, step):
        return f"{self.name}.{step}@{self.version}"

    def definition(self):
        definition = copy.deepcopy(self.descriptor)
        for node in definition["nodes"].values():
            node["implementation"] = self.implementation(node["implementation"])
        return definition

    def resource_key(self, node, inputs):
        provider=node.get("resource")
        field=node.get("options",{}).get("resourceKeyInput")
        if field is None: return provider
        reference=inputs.get(field)
        if not provider or not isinstance(reference,str) or not re.fullmatch(r"[a-zA-Z0-9_.-]{1,80}",reference):
            raise ValidationError("INVALID_CREDENTIAL_REFERENCE","Use a non-secret opaque credential reference")
        key=provider+":"+reference
        if len(key)>200: raise ValidationError("RESOURCE_KEY_TOO_LONG","Account resource key exceeds 200 characters")
        return key
