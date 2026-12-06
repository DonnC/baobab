export const SYSTEM_METRIC = 'SystemMetric';
export const METRIC_SUMMARY_FIELDS = ['name', 'metric', 'tags', 'instance', 'count', 'average_ms', 'max_ms', 'since', 'modified_at'];
export const METRIC_SORTS = [
  {value: 'modified_at', label: 'Last published'},
  {value: 'count', label: 'Count'},
  {value: 'average_ms', label: 'Average time'},
  {value: 'max_ms', label: 'Maximum time'}
] as const;
