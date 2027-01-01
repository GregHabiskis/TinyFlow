// SPDX-License-Identifier: GPL-3.0-or-later
#include <gio/gio.h>

#define ITEM "org.kde.StatusNotifierItem"
#define MENU "com.canonical.dbusmenu"
#define WATCHER "org.kde.StatusNotifierWatcher"
#define ITEM_PATH "/StatusNotifierItem"
#define MENU_PATH "/MenuBar"

static const char xml[] =
 "<node><interface name='" ITEM "'>"
 "<method name='ContextMenu'><arg type='i' direction='in'/><arg type='i' direction='in'/></method>"
 "<method name='Activate'><arg type='i' direction='in'/><arg type='i' direction='in'/></method>"
 "<method name='SecondaryActivate'><arg type='i' direction='in'/><arg type='i' direction='in'/></method>"
 "<method name='Scroll'><arg type='i' direction='in'/><arg type='s' direction='in'/></method>"
 "<property name='Category' type='s' access='read'/><property name='Id' type='s' access='read'/>"
 "<property name='Title' type='s' access='read'/><property name='Status' type='s' access='read'/>"
 "<property name='WindowId' type='u' access='read'/><property name='IconName' type='s' access='read'/>"
 "<property name='IconThemePath' type='s' access='read'/><property name='IconPixmap' type='a(iiay)' access='read'/>"
 "<property name='AttentionIconName' type='s' access='read'/><property name='AttentionIconPixmap' type='a(iiay)' access='read'/>"
 "<property name='OverlayIconName' type='s' access='read'/><property name='OverlayIconPixmap' type='a(iiay)' access='read'/>"
 "<property name='ToolTip' type='(sa(iiay)ss)' access='read'/><property name='ItemIsMenu' type='b' access='read'/>"
 "<property name='Menu' type='o' access='read'/></interface>"
 "<interface name='" MENU "'>"
 "<method name='GetLayout'><arg type='i' direction='in'/><arg type='i' direction='in'/><arg type='as' direction='in'/><arg type='u' direction='out'/><arg type='(ia{sv}av)' direction='out'/></method>"
 "<method name='GetGroupProperties'><arg type='ai' direction='in'/><arg type='as' direction='in'/><arg type='a(ia{sv})' direction='out'/></method>"
 "<method name='GetProperty'><arg type='i' direction='in'/><arg type='s' direction='in'/><arg type='v' direction='out'/></method>"
 "<method name='Event'><arg type='i' direction='in'/><arg type='s' direction='in'/><arg type='v' direction='in'/><arg type='u' direction='in'/></method>"
 "<method name='EventGroup'><arg type='a(isvu)' direction='in'/><arg type='ai' direction='out'/></method>"
 "<method name='AboutToShow'><arg type='i' direction='in'/><arg type='b' direction='out'/></method>"
 "<method name='AboutToShowGroup'><arg type='ai' direction='in'/><arg type='ai' direction='out'/><arg type='ai' direction='out'/></method>"
 "<property name='Version' type='u' access='read'/><property name='TextDirection' type='s' access='read'/>"
 "<property name='Status' type='s' access='read'/><property name='IconThemePath' type='as' access='read'/>"
 "<signal name='LayoutUpdated'><arg type='u'/><arg type='i'/></signal>"
 "<signal name='ItemsPropertiesUpdated'><arg type='a(ia{sv})'/><arg type='a(ias)'/></signal>"
 "</interface></node>";

static GDBusConnection *connection;
static guint item_reg, menu_reg, watch_id;
static char *icon, *icon_dir;
static void (*show_cb)(void), (*quit_cb)(void);

void tray_stop(void);

static gboolean valid_id(gint id) { return id >= 0 && id <= 2; }

static GVariant *properties(gint id, const gchar *const *names)
{
    GVariantBuilder b;
    g_variant_builder_init(&b, G_VARIANT_TYPE_VARDICT);
    if (id == 0) {
        if (!names || !*names || g_strv_contains(names, "children-display"))
            g_variant_builder_add(&b, "{sv}", "children-display", g_variant_new_string("submenu"));
    } else if (valid_id(id)) {
        if (!names || !*names || g_strv_contains(names, "label"))
            g_variant_builder_add(&b, "{sv}", "label", g_variant_new_string(id == 1 ? "Control center" : "Quit"));
        if (!names || !*names || g_strv_contains(names, "enabled"))
            g_variant_builder_add(&b, "{sv}", "enabled", g_variant_new_boolean(TRUE));
        if (!names || !*names || g_strv_contains(names, "visible"))
            g_variant_builder_add(&b, "{sv}", "visible", g_variant_new_boolean(TRUE));
    }
    return g_variant_builder_end(&b);
}

static GVariant *layout(gint id, gint depth, const gchar *const *names)
{
    GVariantBuilder children;
    g_variant_builder_init(&children, G_VARIANT_TYPE("av"));
    if (id == 0 && depth != 0) {
        for (int i = 1; i <= 2; i++)
            g_variant_builder_add(&children, "v", layout(i, 0, names));
    }
    return g_variant_new("(i@a{sv}@av)", id, properties(id, names), g_variant_builder_end(&children));
}

static void event(gint id, const char *name)
{
    if (connection && g_str_equal(name, "clicked")) {
        void (*cb)(void) = id == 1 ? show_cb : id == 2 ? quit_cb : NULL;
        if (cb) cb();
    }
}

static void method_call(GDBusConnection *bus, const gchar *sender, const gchar *path,
                        const gchar *iface, const gchar *method, GVariant *args,
                        GDBusMethodInvocation *inv, gpointer data)
{
    (void)bus; (void)sender; (void)path; (void)data;
    if (g_str_equal(iface, ITEM)) {
        if (g_str_equal(method, "Activate") && connection && show_cb) show_cb();
        g_dbus_method_invocation_return_value(inv, NULL);
    } else if (g_str_equal(method, "GetLayout")) {
        gint id, depth; gchar **names;
        g_variant_get(args, "(ii^as)", &id, &depth, &names);
        if (!valid_id(id))
            g_dbus_method_invocation_return_dbus_error(inv, MENU ".Error.InvalidMenuItem", "Unknown menu item");
        else
            g_dbus_method_invocation_return_value(inv, g_variant_new("(u@(ia{sv}av))", 1u, layout(id, depth, (const gchar *const *)names)));
        g_strfreev(names);
    } else if (g_str_equal(method, "GetGroupProperties")) {
        GVariant *ids; gchar **names; GVariantIter iter; gint id; GVariantBuilder b;
        g_variant_get(args, "(@ai^as)", &ids, &names);
        g_variant_builder_init(&b, G_VARIANT_TYPE("a(ia{sv})"));
        g_variant_iter_init(&iter, ids);
        while (g_variant_iter_next(&iter, "i", &id))
            if (valid_id(id)) g_variant_builder_add(&b, "(i@a{sv})", id, properties(id, (const gchar *const *)names));
        g_dbus_method_invocation_return_value(inv, g_variant_new("(@a(ia{sv}))", g_variant_builder_end(&b)));
        g_variant_unref(ids); g_strfreev(names);
    } else if (g_str_equal(method, "GetProperty")) {
        gint id; const char *name; GVariant *props, *value = NULL;
        g_variant_get(args, "(i&s)", &id, &name);
        if (valid_id(id)) {
            props = g_variant_ref_sink(properties(id, NULL));
            value = g_variant_lookup_value(props, name, NULL);
            g_variant_unref(props);
        }
        if (value) {
            g_dbus_method_invocation_return_value(inv, g_variant_new("(v)", value));
            g_variant_unref(value);
        } else g_dbus_method_invocation_return_dbus_error(inv, MENU ".Error.InvalidProperty", "Unknown property");
    } else if (g_str_equal(method, "Event")) {
        gint id; const char *name;
        g_variant_get_child(args, 0, "i", &id);
        g_variant_get_child(args, 1, "&s", &name);
        event(id, name);
        g_dbus_method_invocation_return_value(inv, NULL);
    } else if (g_str_equal(method, "EventGroup")) {
        GVariant *events = g_variant_get_child_value(args, 0), *entry;
        GVariantIter iter; GVariantBuilder errors;
        g_variant_builder_init(&errors, G_VARIANT_TYPE("ai"));
        g_variant_iter_init(&iter, events);
        while ((entry = g_variant_iter_next_value(&iter))) {
            gint id; const char *name;
            g_variant_get_child(entry, 0, "i", &id);
            g_variant_get_child(entry, 1, "&s", &name);
            if (valid_id(id)) event(id, name);
            else g_variant_builder_add(&errors, "i", id);
            g_variant_unref(entry);
        }
        g_variant_unref(events);
        g_dbus_method_invocation_return_value(inv, g_variant_new("(@ai)", g_variant_builder_end(&errors)));
    } else if (g_str_equal(method, "AboutToShow")) {
        g_dbus_method_invocation_return_value(inv, g_variant_new("(b)", FALSE));
    } else if (g_str_equal(method, "AboutToShowGroup")) {
        GVariant *ids = g_variant_get_child_value(args, 0); GVariantIter iter; gint id;
        GVariantBuilder updates, errors;
        g_variant_builder_init(&updates, G_VARIANT_TYPE("ai"));
        g_variant_builder_init(&errors, G_VARIANT_TYPE("ai"));
        g_variant_iter_init(&iter, ids);
        while (g_variant_iter_next(&iter, "i", &id))
            if (!valid_id(id)) g_variant_builder_add(&errors, "i", id);
        g_variant_unref(ids);
        g_dbus_method_invocation_return_value(inv, g_variant_new("(@ai@ai)", g_variant_builder_end(&updates), g_variant_builder_end(&errors)));
    }
}

static GVariant *get_property(GDBusConnection *bus, const gchar *sender, const gchar *path,
                              const gchar *iface, const gchar *name, GError **error, gpointer data)
{
    (void)bus; (void)sender; (void)path; (void)error; (void)data;
    if (g_str_equal(iface, MENU)) {
        if (g_str_equal(name, "Version")) return g_variant_new_uint32(3);
        if (g_str_equal(name, "TextDirection")) return g_variant_new_string("ltr");
        if (g_str_equal(name, "Status")) return g_variant_new_string("normal");
        if (g_str_equal(name, "IconThemePath")) return g_variant_new_strv(NULL, 0);
    } else {
        if (g_str_equal(name, "Category")) return g_variant_new_string("ApplicationStatus");
        if (g_str_equal(name, "Id")) return g_variant_new_string("tinyflow");
        if (g_str_equal(name, "Title")) return g_variant_new_string("TinyFlow");
        if (g_str_equal(name, "Status")) return g_variant_new_string("Active");
        if (g_str_equal(name, "WindowId")) return g_variant_new_uint32(0);
        if (g_str_equal(name, "IconName")) return g_variant_new_string(icon);
        if (g_str_equal(name, "IconThemePath")) return g_variant_new_string(icon_dir);
        if (g_str_has_suffix(name, "Pixmap")) return g_variant_new_array(G_VARIANT_TYPE("(iiay)"), NULL, 0);
        if (g_str_equal(name, "AttentionIconName") || g_str_equal(name, "OverlayIconName")) return g_variant_new_string("");
        if (g_str_equal(name, "ToolTip")) return g_variant_new("(s@a(iiay)ss)", icon, g_variant_new_array(G_VARIANT_TYPE("(iiay)"), NULL, 0), "TinyFlow", "");
        if (g_str_equal(name, "ItemIsMenu")) return g_variant_new_boolean(FALSE);
        if (g_str_equal(name, "Menu")) return g_variant_new_object_path(MENU_PATH);
    }
    return NULL;
}

static const GDBusInterfaceVTable vtable = { method_call, get_property, NULL, { 0 } };

static void registered(GObject *source, GAsyncResult *result, gpointer data)
{
    GVariant *reply = g_dbus_connection_call_finish(G_DBUS_CONNECTION(source), result, NULL);
    (void)data;
    if (reply) g_variant_unref(reply);
}

static void appeared(GDBusConnection *bus, const gchar *name, const gchar *owner, gpointer data)
{
    (void)name; (void)data;
    if (connection)
        g_dbus_connection_call(bus, owner, "/StatusNotifierWatcher", WATCHER,
                               "RegisterStatusNotifierItem", g_variant_new("(s)", ITEM_PATH),
                               NULL, G_DBUS_CALL_FLAGS_NONE, -1, NULL, registered, NULL);
}

void tray_start(GDBusConnection *bus, const char *absolute_svg_path, void (*show)(void), void (*quit)(void))
{
    GError *error = NULL;
    GDBusNodeInfo *node;
    if (connection) { g_warning("tray already started"); return; }
    g_return_if_fail(G_IS_DBUS_CONNECTION(bus));
    g_return_if_fail(absolute_svg_path && g_path_is_absolute(absolute_svg_path));
    node = g_dbus_node_info_new_for_xml(xml, &error);
    if (!node) goto fail;
    connection = bus;
    icon = g_strdup(absolute_svg_path);
    icon_dir = g_path_get_dirname(icon);
    show_cb = show; quit_cb = quit;
    item_reg = g_dbus_connection_register_object(bus, ITEM_PATH, g_dbus_node_info_lookup_interface(node, ITEM), &vtable, NULL, NULL, &error);
    if (item_reg)
        menu_reg = g_dbus_connection_register_object(bus, MENU_PATH, g_dbus_node_info_lookup_interface(node, MENU), &vtable, NULL, NULL, &error);
    g_dbus_node_info_unref(node);
    if (!item_reg || !menu_reg) goto fail;
    watch_id = g_bus_watch_name_on_connection(bus, WATCHER, G_BUS_NAME_WATCHER_FLAGS_NONE, appeared, NULL, NULL, NULL);
    return;
fail:
    g_warning("Failed to start tray: %s", error ? error->message : "unknown error");
    g_clear_error(&error);
    tray_stop();
}

void tray_stop(void)
{
    if (watch_id) g_bus_unwatch_name(watch_id);
    watch_id = 0;
    if (connection && item_reg) g_dbus_connection_unregister_object(connection, item_reg);
    if (connection && menu_reg) g_dbus_connection_unregister_object(connection, menu_reg);
    item_reg = menu_reg = 0;
    connection = NULL;
    g_clear_pointer(&icon, g_free);
    g_clear_pointer(&icon_dir, g_free);
    show_cb = quit_cb = NULL;
}
