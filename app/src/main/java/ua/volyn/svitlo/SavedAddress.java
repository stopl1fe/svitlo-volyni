package ua.volyn.svitlo;

final class SavedAddress {
    final OutageAddress address;
    final int group;
    final boolean notifications;
    final String name;

    SavedAddress(OutageAddress address, int group, boolean notifications, String name) {
        this.address = address;
        this.group = group;
        this.notifications = notifications;
        this.name = name;
    }

    boolean manual() {
        return address == null;
    }

    String location() {
        return manual() ? "Підчерга " + Schedule.groupName(group) : address.label();
    }

    String id() {
        return manual() ? "manual-" + group : address.id();
    }

    String label() {
        return name.isEmpty() ? location() : name + " · " + location();
    }

    String summary() {
        if (manual()) return "Без адреси · лише графік";
        return group < 0 ? "Без погодинного графіка" : "Підчерга " + Schedule.groupName(group);
    }
}
