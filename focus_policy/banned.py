"""Apps that are uninstalled as soon as they are on the phone: all food delivery.

kuhy, 2026-12-29: food delivery apps should be "automatically uninstalled on
detection and completely permanently unavailable". Being hidden was not enough:
that day Play installed Uber Eats, and it could be opened for four minutes
before the next pass blocked it.

An entry is matched on whole labels, like every other prefix list: ``com.ubercab``
covers ``com.ubercab.eats``, but not ``com.ubercabs``. So one entry covers the
apps of every restaurant that a platform builds apps for (``com.restaumatic``).
All ids were taken from Play search results in 19 countries on 2026-12-29: a
mistyped id does nothing and looks just like a working block.

Not here: diet catering (he lifted the block of Kuchnia Vikinga himself),
supermarket loyalty apps, Too Good To Go (pickup only), games and recipes.
``pl.allegro`` is not food; it is only hidden, see ``packages.py``.
"""

from __future__ import annotations

# What delivers in Poland.
_POLAND = (
    "com.bolt.deliveryclient",
    "com.glovo",
    # Uber itself too: its app sells Uber Eats as well.
    "com.ubercab",
    "com.wolt.android",
    "com.yourdelivery.pyszne",
    "pl.foodango.app",
    # Groceries within the hour.
    "com.lisek.app",
    "pl.frisco.app",
    "pl.jush.app",
    "pl.mamyito",
    # Chains that take the order in their own app.
    "com.burgerkingpl",
    "com.kfc_polska",
    "com.mcdonalds.mobileapp",
    "com.pasibus.loyalty",
    "com.pizzahutpl",
    "com.pizzawings.driver",
    "com.s4d.dagrasso_pl.prd",
    "com.sushi.icons",
    "pl.bafrakebab.bafrakebab",
    "pl.dominium",
    "pl.topsushi.app",
    "pl.xgg.chickenkebab",
)

# Platforms that build an ordering app for each restaurant, under one prefix.
_RESTAURANT_APP_BUILDERS = (
    "app.chooice.choiceqr",
    "com.appsmart",
    "com.epitglobal",
    "com.expremio",
    "com.foodbooking",
    "com.foodpicasso",
    "com.ithinkers",
    "com.restaumatic",
    "com.upmenu",
    "ie.flipdish",
    "it.xmenu",
)

# The rest of the world: each of them can be installed from Poland as well.
_ABROAD = (
    "br.com.brainweb.ifood",
    "com.application.zomato",
    "com.ca.fantuan.customer",
    "com.coupang.mobile.eats",
    "com.dd.doordash",
    "com.deliveroo.orderapp",
    "com.dominospizza",
    "com.fooddrop.customer",
    "com.foodracers.app",
    "com.getir",
    "com.global.foodpanda.android",
    "com.grability.rappi",
    "com.grofers.customerapp",
    "com.grubhub.android",
    "com.hellofresh.androidapp",
    "com.hungerstation.android.web",
    "com.inovel.app.yemeksepeti",
    "com.instacart.client",
    "com.justeat.app",
    "com.logicx.potafo",
    "com.main.gopuff",
    "com.pedidosya",
    "com.pickery.app",
    "com.picnic.android",
    "com.postmates.android",
    "com.sankuai.sailor.afooddelivery",
    "com.seamlessweb.android.view",
    "com.t2s.foodhub",
    "com.takeaway.android",
    "com.talabat",
    "com.toters.customer",
    "com.trendyol.go",
    "com.trycaviar.customer",
    "com.xiaojukeji.didi.global.customer",
    "com.yopeso.lieferando",
    "com.zeptoconsumerapp",
    "cz.rohlik.app",
    "de.flaschenpost.app",
    "de.knuspr.app",
    "in.swiggy.android",
    "rs.mrdonesi.mobile",
    "ru.foodfox.client",
    "se.onlinepizza",
    "sk.azet.bistro",
    "uk.takeaway.android",
)

BANNED_PACKAGES = frozenset({*_POLAND, *_RESTAURANT_APP_BUILDERS, *_ABROAD})
