// SPDX-License-Identifier: GPL-3.0-or-later
// Only this GIO service and the AppImage mount stay up between dictations.
#include <gio/gio.h>
#include <glib-unix.h>
#include <string.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <unistd.h>

void tray_start(GDBusConnection *, const char *, void (*)(void), void (*)(void));
void tray_stop(void);

static GApplication *app;
static int channel = -1;
static guint watch, pending;

static void detach(void) {
    if (channel != -1) close(channel);  // EOF tells the worker to quit.
    channel = -1;
    watch = pending = 0;
}

static void quit(void) {
    g_application_quit(app);
}

static gboolean receive(int fd, GIOCondition condition, gpointer unused) {
    char replies[64];
    ssize_t n = read(fd, replies, sizeof replies);
    if (n <= 0) {
        if (n < 0 && errno == EINTR) return G_SOURCE_CONTINUE;
        detach();
        return G_SOURCE_REMOVE;
    }
    for (ssize_t i = 0; i < n; i++) {
        // A late idle notice must not discard a new hotkey in flight.
        if (replies[i] == 'A' && pending) pending--;
        if (replies[i] == 'Q') quit();
        if (replies[i] == 'I' && pending == 0) {
            detach();
            return G_SOURCE_REMOVE;
        }
    }
    return G_SOURCE_CONTINUE;
}

static gboolean launch(void) {
    int pair[2];
    if (socketpair(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0, pair)) {
        g_warning("Cannot open worker channel: %s", g_strerror(errno));
        return FALSE;
    }
    g_autoptr(GSubprocessLauncher) launcher = g_subprocess_launcher_new(G_SUBPROCESS_FLAGS_NONE);
    g_subprocess_launcher_take_fd(launcher, pair[1], 3);
    g_autoptr(GError) error = NULL;
    g_autofree char *script = g_build_filename(g_getenv("TINYFLOW_DIR"), "main.py", NULL);
    g_autoptr(GSubprocess) worker = g_subprocess_launcher_spawn(
        launcher, &error, "python3", "-EsB", script, NULL);
    if (!worker) {
        g_warning("Cannot start TinyFlow: %s", error->message);
        close(pair[0]);
        return FALSE;
    }
    channel = pair[0];
    watch = g_unix_fd_add(channel, G_IO_IN | G_IO_HUP | G_IO_ERR, receive, NULL);
    return TRUE;
}

static void dispatch(char command) {
    if (channel < 0 && !launch()) return;
    if (send(channel, &command, 1, MSG_NOSIGNAL | MSG_DONTWAIT) == 1) {
        pending++;
    } else if (errno == EPIPE || errno == ECONNRESET) {
        g_source_remove(watch);
        detach();
        if (launch() && send(channel, &command, 1, MSG_NOSIGNAL) == 1) pending++;
    }
}

static void show(void) { dispatch('S'); }

static void action(GSimpleAction *which, GVariant *parameter, gpointer unused) {
    const char *name = g_action_get_name(G_ACTION(which));
    if (g_str_equal(name, "quit")) quit();
    else if (g_str_equal(name, "show")) show();
    else dispatch('T');
}

static gboolean stop(gpointer unused) {
    quit();
    return G_SOURCE_REMOVE;
}

static void shutdown_app(GApplication *self, gpointer unused) {
    if (watch) g_source_remove(watch);
    detach();
    tray_stop();
}

static void startup(GApplication *self, gpointer unused) {
    g_application_hold(self);
    g_autofree char *icon = g_build_filename(g_getenv("TINYFLOW_DIR"), "tinyflow.svg", NULL);
    tray_start(g_application_get_dbus_connection(self), icon, show, quit);
    g_unix_signal_add(SIGTERM, stop, NULL);
    g_unix_signal_add(SIGINT, stop, NULL);
    // Initialize a new install, or refresh a moved AppImage's login entry.
    // A disabled login entry stays disabled. Normal login requires no Python.
    const char *config = g_get_user_config_dir();
    g_autofree char *settings = g_build_filename(config, "tinyflow", "settings.json", NULL);
    g_autofree char *desktop = g_build_filename(config, "autostart", "org.tinyflow.Linux.desktop", NULL);
    g_autofree char *entry = NULL;
    const char *image = g_getenv("APPIMAGE");
    if (!g_file_test(settings, G_FILE_TEST_EXISTS) ||
        (image && g_file_get_contents(desktop, &entry, NULL, NULL) && !strstr(entry, image)))
        dispatch('B');
}

static int command_line(GApplication *self, GApplicationCommandLine *cmd, gpointer unused) {
    int argc;
    g_auto(GStrv) args = g_application_command_line_get_arguments(cmd, &argc);
    if (argc == 1) return 0;
    if (argc != 2) return 2;
    if (g_str_equal(args[1], "--toggle")) dispatch('T');
    else if (g_str_equal(args[1], "--show")) show();
    else if (!g_str_equal(args[1], "--tray")) return 2;
    return 0;
}

int main(int argc, char **argv) {
    umask(0077);
    app = g_application_new("org.tinyflow.Linux", G_APPLICATION_HANDLES_COMMAND_LINE);
    const GActionEntry actions[] = {{.name="show", .activate=action},
                                    {.name="toggle", .activate=action},
                                    {.name="quit", .activate=action}};
    g_action_map_add_action_entries(G_ACTION_MAP(app), actions, G_N_ELEMENTS(actions), NULL);
    g_signal_connect(app, "startup", G_CALLBACK(startup), NULL);
    g_signal_connect(app, "shutdown", G_CALLBACK(shutdown_app), NULL);
    g_signal_connect(app, "command-line", G_CALLBACK(command_line), NULL);
    int result = g_application_run(app, argc, argv);
    g_object_unref(app);
    return result;
}
