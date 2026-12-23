// A new user's first password is set after saving, with the key button (Set password) at the top of the form, unless
// people in this workspace sign in through a directory or single sign-on. The note says so where it is needed.
frm.on('refresh', (_value, frm) => {
  frm.set_intro(frm.is_new()
    ? 'Save the user first. Then set their first password with the key button (Set password) at the top of the form.'
    : null);
});
