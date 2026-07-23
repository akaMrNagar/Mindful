/*
 *
 *  * Copyright (c) 2024 Mindful (https://github.com/akaMrNagar/Mindful)
 *  * Author : Pawan Nagar (https://github.com/akaMrNagar)
 *  *
 *  * This source code is licensed under the GPL-2.0 license license found in the
 *  * LICENSE file in the root directory of this source tree.
 *
 */

import 'package:fluentui_system_icons/fluentui_system_icons.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:mindful/config/hero_tags.dart';
import 'package:mindful/core/enums/item_position.dart';
import 'package:mindful/core/extensions/ext_build_context.dart';
import 'package:mindful/core/extensions/ext_duration.dart';
import 'package:mindful/models/app_info.dart';
import 'package:mindful/providers/restrictions/apps_restrictions_provider.dart';
import 'package:mindful/ui/common/default_list_tile.dart';
import 'package:mindful/ui/dialogs/timer_picker_dialog.dart';
import 'package:mindful/ui/transitions/default_hero.dart';

class AppSessionTimerTile extends ConsumerWidget {
  const AppSessionTimerTile({
    required this.appInfo,
    required this.sessionTimerSec,
    super.key,
  });

  final AppInfo appInfo;
  final int sessionTimerSec;

  @override
  Widget build(BuildContext context, WidgetRef ref) => DefaultHero(
        tag: HeroTags.appSessionTimerTileTag(appInfo.packageName),
        child: DefaultListTile(
          position: ItemPosition.mid,
          titleText: context.locale.app_session_timer_tile_title,
          subtitleText: sessionTimerSec > 0
              ? Duration(seconds: sessionTimerSec).toTimeFull(context)
              : context.locale.app_limit_status_not_set,
          leadingIcon: FluentIcons.timer_20_regular,
          enabled: !appInfo.isImpSysApp,
          onPressed: () => _pickSessionTimer(context, ref),
        ),
      );

  Future<void> _pickSessionTimer(
    BuildContext context,
    WidgetRef ref,
  ) async {
    final newTimer = await showAppSessionTimerPicker(
      appInfo: appInfo,
      context: context,
      heroTag: HeroTags.appSessionTimerTileTag(appInfo.packageName),
      initialTime: sessionTimerSec,
    );

    if (newTimer == null || newTimer == sessionTimerSec) return;
    ref
        .read(appsRestrictionsProvider.notifier)
        .updateAppSessionTimer(appInfo.packageName, newTimer);
  }
}
