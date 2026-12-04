import unittest
from datetime import date

from baobab_cli.services.app_data_export import DocumentMeta, build_data_file, order_documents


def meta(name, **fields):
    return DocumentMeta(name, {field: spec for field, spec in fields.items()})


METADATA = {
    'Project': meta('Project', project_name={'fieldtype': 'data'}, start_date={'fieldtype': 'date'},
                    task={'fieldtype': 'link', 'options': 'Task'}),
    'Task': meta('Task', subject={'fieldtype': 'data'}, project={'fieldtype': 'link', 'options': 'Project'},
                 assigned_to={'fieldtype': 'link', 'options': 'User'},
                 sub_task_items={'fieldtype': 'table', 'options': 'SubTaskItem'}),
    'SubTaskItem': meta('SubTaskItem', title={'fieldtype': 'data'}, due_date={'fieldtype': 'date'}),
}
METADATA['SubTaskItem'].is_child = True


class AppDataExportTest(unittest.TestCase):
    def test_links_become_references_and_a_cycle_becomes_a_change(self):
        records = {
            'Project': [{'id': 'p1', 'name': 'Launch', 'project_name': 'Launch', 'start_date': '2026-12-01',
                         'task': 't1', 'owner': 'someone@example.org'}],
            'Task': [{'id': 't1', 'name': 'TSK-2026-00001', 'subject': 'Plan', 'project': 'p1', 'assigned_to': 'u9',
                      'sub_task_items': [{'id': 'r1', 'parent': 't1', 'title': 'Scope', 'due_date': '2026-12-06'}]}],
        }
        comments = [{'id': 'c1', 'comment_type': 'Comment', 'reference_type': 'Task', 'reference_id': 't1',
                     'comment_by': 'amara@example.org', 'content': 'Agreed'},
                    {'id': 'c2', 'reference_type': 'Task', 'reference_id': 'elsewhere', 'content': 'Not ours'}]

        data, report = build_data_file(METADATA, records, comments, date(2026, 12, 4), relative_dates=True)

        project, task, comment = data['records']
        self.assertEqual({'key': 'project-launch', 'document': 'Project',
                          'values': {'project_name': 'Launch', 'start_date': {'$days': -3}}}, project)
        self.assertEqual({'subject': 'Plan', 'project': {'$ref': 'project-launch'},
                          'sub_task_items': [{'title': 'Scope', 'due_date': {'$days': 2}}]}, task['values'])
        self.assertEqual('task-tsk-2026-00001', task['key'])
        self.assertEqual([{'record': 'project-launch', 'values': {'task': {'$ref': 'task-tsk-2026-00001'}}}], data['changes'])
        self.assertEqual({'$ref': 'task-tsk-2026-00001'}, comment['values']['reference_id'])
        self.assertEqual({'Task.assigned_to': 1}, report.dropped_links)
        self.assertEqual(1, report.comments)

    def test_fixed_dates_stay_as_written(self):
        data, _ = build_data_file(METADATA, {'Project': [{'id': 'p1', 'name': 'A', 'start_date': '2026-12-01'}]}, [],
                                  date(2026, 12, 4), relative_dates=False)
        self.assertEqual('2026-12-01', data['records'][0]['values']['start_date'])

    def test_documents_come_before_the_ones_that_link_to_them(self):
        self.assertEqual(['Project', 'Task'], order_documents(['Task', 'Project'], {
            'Task': METADATA['Task'], 'Project': meta('Project', project_name={'fieldtype': 'data'})}))


if __name__ == '__main__':
    unittest.main()
