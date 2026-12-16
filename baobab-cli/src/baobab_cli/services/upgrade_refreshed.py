"""Rows Baobab itself rewrites when it starts with a new release, and which part of each must still survive.

An installed app's version, the migration ledger and the scripts and pages an app ships all change in an ordinary
release. Their rows are compared without the values the release owns. What people changed stays fully protected: a
shipped script or page counts as the release's own only while its content still matches the fingerprint it shipped with.
"""
from __future__ import annotations
from dataclasses import dataclass
import re

AUDIT = ('modified_at', 'modified_by', 'version')
DATA = 'additional_data'
# The fields WebPageBootstrapper fingerprints, in its order.
PAGE_FIELDS = ('title', 'template', 'script', 'styles')


@dataclass(frozen=True)
class Refreshed:
    """`columns` and `data` (keys of additional_data) may change; only where `when` holds, if it is given."""
    columns: tuple[str, ...] = ()
    data: tuple[str, ...] = ()
    when: str = ''
    grows: str = ''  # A list in additional_data that may gain entries and never lose one.


def _lines(value: str) -> str:
    return f"replace(coalesce({value}, ''), E'\\r\\n', E'\\n')"


def _sha(content: str) -> str:
    return f"encode(sha256({content}), 'hex')"


def _page_content() -> str:
    value = {field: field if field == 'title' else f"{DATA}->>'{field}'" for field in PAGE_FIELDS}
    return ' || '.join(f"convert_to('{field}=' || {_lines(value[field])}, 'UTF8') || '\\x00'::bytea" for field in PAGE_FIELDS)


_SCRIPT = _lines(f"{DATA}->>'script'")
_SCRIPT_AS_SHIPPED = (f"{DATA}->'metadata'->>'shipped_sha256' IN ("
                      + _sha(f"convert_to({_SCRIPT}, 'UTF8')") + ', ' + _sha(f"convert_to({_SCRIPT} || E'\\n', 'UTF8')") + ')')
_PAGE_AS_SHIPPED = f"{DATA}->>'shipped_fingerprint' = " + _sha(_page_content())

REFRESHED: dict[str, tuple[Refreshed, ...]] = {
    # A changeset that ran stays listed; when and how it last ran may change.
    'databasechangelog': (Refreshed(('dateexecuted', 'orderexecuted', 'exectype', 'md5sum', 'description', 'comments', 'tag',
                                     'liquibase', 'contexts', 'labels', 'deployment_id')),),
    'tabinstalledapp': (Refreshed(('app_name', 'app_label', 'app_version', 'package_name', 'manifest_version',
                                   'install_order', *AUDIT), ('author', 'description')),),
    # A schedule someone set in Desk differs from the default and must survive.
    'tabscheduledjob': (Refreshed(('enabled', 'bean_name', 'method_name', 'default_schedule', 'next_run_at', 'last_status',
                                   *AUDIT), ('description',)),
                        Refreshed(('schedule',), when='schedule = default_schedule')),
    'tabclientscript': (Refreshed(('script_version', *AUDIT), ('script', 'metadata'), when=_SCRIPT_AS_SHIPPED),),
    'tabwebpage': (Refreshed(('title', 'module', 'enabled', 'is_public', *AUDIT),
                             ('template', 'script', 'styles', 'shipped_fingerprint'), when=_PAGE_AS_SHIPPED),),
    # A release may grant its own new actions. Taking one away is a loss.
    'tabrolepermission': (Refreshed(AUDIT, ('actions', 'shipped_actions'), grows='actions'),),
}


def rules(schema: str, table: str) -> tuple[Refreshed, ...]:
    return REFRESHED.get(table.lower(), ()) if schema == 'public' else ()


def grows(schema: str, table: str) -> str:
    return next((rule.grows for rule in rules(schema, table) if rule.grows), '')


def compared_values(schema: str, table: str, columns: list[str], quote) -> list[str]:
    """The SQL values that identify a row: every column, without what a release may rewrite."""
    values = []
    for column in columns:
        value = quote(column)
        for rule in rules(schema, table):
            if column == DATA and rule.data:
                kept = f"({value} - ARRAY[{','.join(repr(key) for key in rule.data)}]::text[])"
            elif column in rule.columns:
                kept = 'NULL'
            else:
                continue
            value = f"CASE WHEN coalesce({rule.when}, false) THEN {kept} ELSE {value} END" if rule.when else kept
        if value != 'NULL': values.append(value)
    return values


def entries(value: str | None) -> set[str]:
    """The names in a stored list, written as JSON or separated by commas."""
    return set(re.findall(r'[\w*.:-]+', value or ''))
