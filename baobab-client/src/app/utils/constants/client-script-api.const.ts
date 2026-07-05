export interface ClientScriptApiSnippet {
  label: string;
  snippet: string;
}

export const CLIENT_SCRIPT_API_SNIPPETS: ClientScriptApiSnippet[] = [
  {
    label: 'Refresh Hook',
    snippet: "frm.on('refresh', (_value, frm) => {\n  frm.set_intro('Ready', 'green');\n});"
  },
  {
    label: 'Field Change',
    snippet: "frm.on('status', (value, frm) => {\n  frm.set_value('notes', `Status changed to ${value}`);\n});"
  },
  {
    label: 'Require Field',
    snippet: "frm.set_df_property('priority', 'reqd', true);"
  },
  {
    label: 'Filter Link',
    snippet: "frm.set_filter('project', { status: 'Active' });\nfrm.refresh_link('project');"
  },
  {
    label: 'Readonly After Save',
    snippet: "frm.on('refresh', (_value, frm) => {\n  if (!frm.is_new()) {\n    frm.set_readonly(true);\n  }\n});"
  },
  {
    label: 'Message',
    snippet: "frm.msgprint('Client script is running.');"
  }
];
