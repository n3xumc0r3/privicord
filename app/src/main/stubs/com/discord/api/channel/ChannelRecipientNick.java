package com.discord.api.channel;

public final class ChannelRecipientNick {

    private final long id;
    private final String nick;

    public ChannelRecipientNick(long id, String nick) {
        this.id = id;
        this.nick = nick;
    }

    /** userId */
    public final long a() { return id; }

    /** userId (second accessor) */
    public final long b() { return id; }

    /** nickname */
    public final String c() { return nick; }
}
