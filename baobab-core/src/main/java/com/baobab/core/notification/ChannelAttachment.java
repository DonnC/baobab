package com.baobab.core.notification;

/**
 * A file sent with a message, such as a record's PDF printout. Only channels whose
 * {@link BaobabNotificationChannel#attachments()} is true receive them; others send the message and its link.
 */
public record ChannelAttachment(String fileName, String contentType, byte[] content) {

    /** Notification data key asking for the record's printout: the Print Layout's title, or empty for the default. */
    public static final String PRINTOUT = "attach_printout";
    /** Set by Baobab only, from trusted server code: {@value #WORKSPACE} prints one complete PDF for every recipient. */
    public static final String PRINTOUT_AS = "printout_as";
    public static final String WORKSPACE = "workspace";
    /** The Notification Rule right needed to choose Printed as "The workspace". */
    public static final String SEND_FULL_PRINTOUTS = "send_full_printouts";
    /** Set by Baobab: who may share the record, so outside addresses get the printout as that person sees it. */
    public static final String PRINTOUT_BY = "printout_by";
    /** The largest printout attached; a larger one is left out and the message keeps its link. */
    public static final int MAX_BYTES = 10 * 1024 * 1024;

    public ChannelAttachment {
        content = content == null ? new byte[0] : content;
    }
}
