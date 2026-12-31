package cc.jaxy.oos.contacts;

import android.content.ContentProviderOperation;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.database.Cursor;
import android.net.Uri;
import android.provider.ContactsContract;
import android.provider.ContactsContract.CommonDataKinds.Email;
import android.provider.ContactsContract.CommonDataKinds.Phone;
import android.provider.ContactsContract.CommonDataKinds.StructuredName;
import android.provider.ContactsContract.Contacts;
import android.provider.ContactsContract.Data;
import android.provider.ContactsContract.RawContacts;
import android.telephony.PhoneNumberUtils;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class ContactStore {
    static final class Contact {
        final long id;
        final Uri lookup;
        final String name;
        final List<Number> numbers = new ArrayList<>();
        String searchName;
        String keypadName;
        String initials;
        String keypadInitials;

        Contact(Cursor cursor) {
            id = cursor.getLong(0);
            lookup = Contacts.getLookupUri(id, cursor.getString(1));
            name = value(cursor, 2);
        }
    }

    static final class Number {
        final long id;
        final String value;
        final int type;
        final String label;
        final String normalized;

        Number(Cursor cursor) {
            id = cursor.getLong(0);
            value = ContactStore.value(cursor, 1);
            type = cursor.getInt(2);
            label = cursor.getString(3);
            normalized = PhoneNumberUtils.normalizeNumber(value);
        }
    }

    static final class Edit {
        final long rawId;
        final int version;
        final List<Number> numbers = new ArrayList<>();
        long nameId = -1;
        String name = "";

        Edit(long rawId, int version) {
            this.rawId = rawId;
            this.version = version;
        }
    }

    private static final String[] CONTACT_COLUMNS = {Contacts._ID, Contacts.LOOKUP_KEY, Contacts.DISPLAY_NAME_PRIMARY};
    private static final String[] NUMBER_COLUMNS = {Phone._ID, Phone.NUMBER, Phone.TYPE, Phone.LABEL, Phone.CONTACT_ID};
    private static final String NUMBER_ORDER = Phone.CONTACT_ID + ", " + Phone.IS_SUPER_PRIMARY + " DESC, "
            + Phone.IS_PRIMARY + " DESC, " + Phone._ID;
    private final ContentResolver resolver;

    ContactStore(ContentResolver resolver) { this.resolver = resolver; }

    List<Contact> list() {
        Map<Long, Contact> people = new LinkedHashMap<>();
        try (Cursor contacts = query(Contacts.CONTENT_URI, CONTACT_COLUMNS, null, null,
                Contacts.SORT_KEY_PRIMARY + " COLLATE LOCALIZED ASC, " + Contacts._ID)) {
            while (contacts.moveToNext()) {
                Contact person = new Contact(contacts);
                people.put(person.id, person);
            }
        }
        try (Cursor numbers = query(Phone.CONTENT_URI, NUMBER_COLUMNS, null, null, NUMBER_ORDER)) {
            while (numbers.moveToNext()) {
                Contact person = people.get(numbers.getLong(4));
                if (person != null) appendNumber(person, numbers);
            }
        }
        return new ArrayList<>(people.values());
    }

    Contact lookup(Uri uri) {
        Contact person;
        try (Cursor contacts = query(uri, CONTACT_COLUMNS, null, null, null)) {
            if (!contacts.moveToFirst()) return null;
            person = new Contact(contacts);
        }
        try (Cursor numbers = query(Phone.CONTENT_URI, NUMBER_COLUMNS, Phone.CONTACT_ID + "=?",
                id(person.id), NUMBER_ORDER)) {
            while (numbers.moveToNext()) appendNumber(person, numbers);
        }
        return person;
    }

    int importSim(int subscriptionId) throws Exception {
        Uri sim = Uri.parse("content://icc/adn/subId/" + subscriptionId);
        Set<String> existing = new HashSet<>();
        for (Contact contact : list()) {
            for (Number number : contact.numbers) existing.add(number.normalized);
        }
        ArrayList<ContentProviderOperation> batch = new ArrayList<>();
        int added = 0;
        try (Cursor entries = query(sim, null, null, null, null)) {
            int nameColumn = entries.getColumnIndexOrThrow("name");
            int numberColumn = entries.getColumnIndexOrThrow("number");
            int emailColumn = entries.getColumnIndex("emails");
            while (entries.moveToNext()) {
                String number = value(entries, numberColumn).trim();
                String normalized = PhoneNumberUtils.normalizeNumber(number);
                if (normalized.isEmpty() || !existing.add(normalized)) continue;
                int rawIndex = batch.size();
                batch.add(ContentProviderOperation.newInsert(RawContacts.CONTENT_URI)
                        .withValue(RawContacts.ACCOUNT_NAME, null).withValue(RawContacts.ACCOUNT_TYPE, null)
                        .withYieldAllowed(true).build());
                String name = value(entries, nameColumn).trim();
                if (!name.isEmpty()) {
                    batch.add(importData(rawIndex, StructuredName.CONTENT_ITEM_TYPE)
                            .withValue(StructuredName.DISPLAY_NAME, name).build());
                }
                batch.add(importData(rawIndex, Phone.CONTENT_ITEM_TYPE)
                        .withValue(Phone.NUMBER, number).withValue(Phone.TYPE, Phone.TYPE_MOBILE).build());
                if (emailColumn >= 0) {
                    for (String email : value(entries, emailColumn).split(",")) {
                        String address = email.trim();
                        if (!address.isEmpty()) {
                            batch.add(importData(rawIndex, Email.CONTENT_ITEM_TYPE)
                                    .withValue(Email.ADDRESS, address).withValue(Email.TYPE, Email.TYPE_OTHER).build());
                        }
                    }
                }
                added++;
            }
        }
        if (!batch.isEmpty()) resolver.applyBatch(ContactsContract.AUTHORITY, batch);
        return added;
    }

    private static ContentProviderOperation.Builder importData(int rawIndex, String type) {
        return ContentProviderOperation.newInsert(Data.CONTENT_URI).withValue(Data.MIMETYPE, type)
                .withValueBackReference(Data.RAW_CONTACT_ID, rawIndex);
    }

    private static void appendNumber(Contact person, Cursor cursor) {
        Number number = new Number(cursor);
        if (!number.value.isEmpty()) person.numbers.add(number);
    }

    Edit editable(Uri lookup) {
        if (lookup == null) return new Edit(-1, 0);
        Uri contact = Contacts.lookupContact(resolver, lookup);
        if (contact == null) return null;
        Edit edit;
        String[] columns = {RawContacts._ID, RawContacts.VERSION, RawContacts.ACCOUNT_NAME, RawContacts.ACCOUNT_TYPE};
        try (Cursor cursor = query(RawContacts.CONTENT_URI, columns,
                RawContacts.CONTACT_ID + "=? AND " + RawContacts.DELETED + "=0", id(ContentUris.parseId(contact)), null)) {
            if (!cursor.moveToFirst() || !cursor.isNull(2) || !cursor.isNull(3)) return null;
            edit = new Edit(cursor.getLong(0), cursor.getInt(1));
            if (cursor.moveToNext()) return null;
        }
        String[] data = {Data._ID, Data.DATA1, Data.DATA2, Data.DATA3, Data.MIMETYPE};
        try (Cursor cursor = query(Data.CONTENT_URI, data, Data.RAW_CONTACT_ID + "=?", id(edit.rawId), Data._ID)) {
            while (cursor.moveToNext()) {
                String type = cursor.getString(4);
                if (Phone.CONTENT_ITEM_TYPE.equals(type)) edit.numbers.add(new Number(cursor));
                else if (StructuredName.CONTENT_ITEM_TYPE.equals(type) && edit.nameId < 0) {
                    edit.nameId = cursor.getLong(0);
                    edit.name = value(cursor, 1);
                }
            }
        }
        return edit;
    }

    void save(Edit edit, String name, List<String> numbers) throws Exception {
        ArrayList<ContentProviderOperation> batch = new ArrayList<>();
        if (edit.rawId < 0) {
            batch.add(ContentProviderOperation.newInsert(RawContacts.CONTENT_URI)
                    .withValue(RawContacts.ACCOUNT_NAME, null).withValue(RawContacts.ACCOUNT_TYPE, null).build());
        } else {
            batch.add(unchanged(edit));
        }
        if (!name.equals(edit.name)) {
            if (edit.nameId < 0) {
                batch.add(insert(edit, StructuredName.CONTENT_ITEM_TYPE)
                        .withValue(StructuredName.DISPLAY_NAME, name).build());
            } else if (name.isEmpty()) {
                batch.add(ContentProviderOperation.newDelete(dataUri(edit.nameId)).withExpectedCount(1).build());
            } else {
                batch.add(ContentProviderOperation.newUpdate(dataUri(edit.nameId))
                        .withValue(StructuredName.DISPLAY_NAME, name).withExpectedCount(1).build());
            }
        }
        for (int i = 0; i < numbers.size(); i++) {
            String number = numbers.get(i);
            if (i >= edit.numbers.size()) {
                if (!number.isEmpty()) batch.add(insert(edit, Phone.CONTENT_ITEM_TYPE)
                        .withValue(Phone.NUMBER, number).withValue(Phone.TYPE, Phone.TYPE_MOBILE).build());
            } else {
                Number original = edit.numbers.get(i);
                if (number.equals(original.value)) continue;
                if (number.isEmpty()) {
                    batch.add(ContentProviderOperation.newDelete(dataUri(original.id)).withExpectedCount(1).build());
                } else {
                    batch.add(ContentProviderOperation.newUpdate(dataUri(original.id))
                            .withValue(Phone.NUMBER, number).withExpectedCount(1).build());
                }
            }
        }
        if (batch.size() > 1) resolver.applyBatch(ContactsContract.AUTHORITY, batch);
    }

    void delete(Edit edit) throws Exception {
        ArrayList<ContentProviderOperation> batch = new ArrayList<>();
        batch.add(unchanged(edit));
        batch.add(ContentProviderOperation.newDelete(rawUri(edit.rawId)).withExpectedCount(1).build());
        resolver.applyBatch(ContactsContract.AUTHORITY, batch);
    }

    private ContentProviderOperation unchanged(Edit edit) {
        return ContentProviderOperation.newAssertQuery(rawUri(edit.rawId)).withValue(RawContacts.VERSION, edit.version)
                .withExpectedCount(1).build();
    }

    private ContentProviderOperation.Builder insert(Edit edit, String type) {
        ContentProviderOperation.Builder operation = ContentProviderOperation.newInsert(Data.CONTENT_URI)
                .withValue(Data.MIMETYPE, type);
        return edit.rawId < 0 ? operation.withValueBackReference(Data.RAW_CONTACT_ID, 0)
                : operation.withValue(Data.RAW_CONTACT_ID, edit.rawId);
    }

    private Cursor query(Uri uri, String[] projection, String selection, String[] args, String order) {
        Cursor cursor = resolver.query(uri, projection, selection, args, order);
        if (cursor == null) throw new IllegalStateException("Contacts provider is unavailable");
        return cursor;
    }

    private static Uri rawUri(long id) { return ContentUris.withAppendedId(RawContacts.CONTENT_URI, id); }
    private static Uri dataUri(long id) { return ContentUris.withAppendedId(Data.CONTENT_URI, id); }
    private static String[] id(long value) { return new String[]{Long.toString(value)}; }
    private static String value(Cursor cursor, int column) {
        String text = cursor.getString(column);
        return text == null ? "" : text;
    }
}
