# A look to try

Northwind, a made-up company, as an example of branding Desk and the sign-in pages.

```bash
python3 rebrand.py apply    # put this look on the local server
python3 rebrand.py reset    # bring the earlier one back
```

| File | Sets in Branding |
| --- | --- |
| `branding.json` | Name, colours, sign-in texts and links |
| `sign-in.css` | Styles of the sign-in pages |
| `logo.png`, `logo-dark.png` | Logo on light and dark |
| `favicon.png` | Browser tab icon |
| `background.png` | Picture behind the sign-in form |

Change the files and apply again to try your own. The `.svg` files are what the pictures were drawn from; Branding takes PNG, JPEG, WebP and ICO.

The sign-in pages need no HTML. To replace it entirely, see [Your own look](../../../../../../../docs/build/single-sign-on.mdx#your-own-look).
