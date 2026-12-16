import { maxLength, required, SchemaPath, validate } from '@angular/forms/signals';

/** The longest password the server stores, in characters. */
const LONGEST = 72;

/** Rules for a new password typed twice. The mismatch is reported on the second field once it has a value. */
export function newPassword(password: SchemaPath<string>, confirm: SchemaPath<string>): void {
  required(password);
  maxLength(password, LONGEST);
  required(confirm);
  maxLength(confirm, LONGEST);
  validate(confirm, ({ value, valueOf }) => value() && value() !== valueOf(password)
    ? { kind: 'mismatch', message: `The passwords don't match.` } : undefined);
}

/** The message to show under the second field, if the two differ. */
export function mismatch(errors: readonly { kind: string; message?: string }[]): string {
  return errors.find(error => error.kind === 'mismatch')?.message ?? '';
}
