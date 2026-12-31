// A new user's first password is set after saving, with the key button (Set password) at the top of the form, unless
// people in this workspace sign in through a directory: then they use their directory account and Baobab keeps no
// password for them. The note says which.
frm.on('refresh', async (_value, frm) => {
  if (!frm.is_new()) { frm.set_intro(null); return; }
  let directory = false;
  try {
    const provider = await frm.call({ method: '/api/users/provider', type: 'GET' });
    directory = (provider?.capabilities ?? []).includes('SYNC');
  } catch { /* no access to the provider: show the password note */ }
  frm.set_intro(directory
    ? 'People here sign in with their directory account. Save the user to give them roles now; their first sign-in links this user, and the next directory sync updates their details.'
    : 'Save the user first. Then set their first password with the key button (Set password) at the top of the form.');
});
