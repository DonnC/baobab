/** Persisted log vocabulary. Sources remain open to app-defined names. */
export const EXCEPTION_LOG = 'ExceptionLog';
export const EXCEPTION_LEVELS = ['TRACE', 'DEBUG', 'INFO', 'WARN', 'ERROR', 'FATAL'] as const;
export const EXCEPTION_SUMMARY_FIELDS = ['name','title','source','level','error_code','origin','occurrences','last_seen','created_at','request_path','request_id','fingerprint'];
export const EXCEPTION_SEARCH_FIELDS = [
  {value:'title',label:'Title'}, {value:'request_id',label:'Reference'},
  {value:'error_code',label:'Error code'}, {value:'request_path',label:'Request path'}
] as const;
