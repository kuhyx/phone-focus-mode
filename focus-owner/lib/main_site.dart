/// Entry point of the public browser version (scripts/build_site_app.sh).
library;

import 'package:focus_owner/site/sim_phone.dart';
import 'package:focus_owner/site/site_shell.dart';
import 'package:material_ui/material_ui.dart';

void main() => runApp(SiteApp(phone: SimPhone()));
