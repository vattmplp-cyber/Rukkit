/*
 * Copyright 2020-2022 RukkitDev Team and contributors.
 *
 * This project uses GNU Affero General Public License v3.0.You can find this license in the following link.
 * 本项目使用 GNU Affero General Public License v3.0 许可证，你可以在下方链接查看:
 *
 * https://github.com/RukkitDev/Rukkit/blob/master/LICENSE
 */

package cn.rukkit.network;

import cn.rukkit.Rukkit;
import cn.rukkit.game.NetworkPlayer;
import cn.rukkit.game.PlayerManager;
import cn.rukkit.game.SaveData;
import cn.rukkit.network.packet.Packet;
import io.netty.channel.group.ChannelGroup;
import io.netty.channel.group.ChannelGroupFuture;
import io.netty.channel.group.ChannelMatcher;
import io.netty.channel.group.DefaultChannelGroup;
import io.netty.channel.Channel;
import io.netty.util.concurrent.GlobalEventExecutor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

public class RoomConnectionManager {
    private final NetworkRoom room;
    // Copy-on-write storage makes snapshots safe while Netty callbacks add/remove players.
    volatile List<RoomConnection> connections = new CopyOnWriteArrayList<RoomConnection>();
    private ChannelGroup CHANNEL_GROUP;

    private PlayerManager playerManager;

    private RoomGameServer server;

    private Logger log;

    /**
     * Add a connection to list.
     * When player registered,this function will add it into management.
     */
    public void add(RoomConnection connection) {
        connections.add(connection);
        playerManager.addWithTeam(connection.player);
        CHANNEL_GROUP.add(connection.handler.ctx.channel());
        room.playerCountChanged();
    }

    public void set(RoomConnection connection, int index) {
        connections.add(connection);
        playerManager.set(index, connection.player);
        CHANNEL_GROUP.add(connection.handler.ctx.channel());
        room.playerCountChanged();
    }

    /**
     * Broadcast a message to all connections.
     *
     * @params msg Packet msg.
     */
    public ChannelGroupFuture broadcast(Packet msg) {
        return CHANNEL_GROUP.writeAndFlush(msg);
    }

    /**
     * Broadcast a message to all connections,but using a ChannelMatcher.
     *
     * @params msg Packet msg.
     * @params matcher ChannelMatcher.
     */
    public ChannelGroupFuture broadcast(Packet msg, ChannelMatcher matcher) {
        return CHANNEL_GROUP.writeAndFlush(msg, matcher);
    }

    /**
     * Flush all connections.
     */
    public ChannelGroup flush() {
        return CHANNEL_GROUP.flush();
    }

    /**
     * Discard a connection.Auto disconnect when connection discorded.
     *
     * @params connection Connection to discard.
     */
    public synchronized boolean discard(RoomConnection connection) {
        if (connection == null) return false;

        Channel channel = null;
        if (connection.handler != null && connection.handler.ctx != null) {
            channel = connection.handler.ctx.channel();
        }

        boolean removedConnection = connections.remove(connection);
        boolean removedChannel = channel != null && CHANNEL_GROUP.remove(channel);

        // Make discard idempotent. channelInactive() can race with explicit cleanup.
        if (!removedConnection && !removedChannel) {
            return false;
        }

        if (channel != null && channel.isActive()) {
            try {
                channel.disconnect();
            } catch (RuntimeException ignored) {}
        }

        NetworkPlayer removedPlayer = connection.player;
        if (removedPlayer != null) {
            boolean wasAdmin = removedPlayer.isAdmin;
            removedPlayer.isAdmin = false;
            removedPlayer.isAfk = false;
            playerManager.remove(removedPlayer);

            // Transfer administrator control exactly once to the first remaining player.
            if (wasAdmin && playerManager.getPlayerCount() > 0) {
                for (NetworkPlayer p : playerManager.getPlayerArray()) {
                    if (!p.isEmpty && p.getConnection() != null) {
                        p.isAdmin = true;
                        try {
                            p.getConnection().handler.ctx.writeAndFlush(Packet.serverInfo(room.config, true));
                        } catch (IOException | RuntimeException ignored) {}
                        break;
                    }
                }
            }
        }

        room.playerCountChanged();
        return true;
    }

    /**
     * Disconnect all Connections.
     */
    public ChannelGroupFuture disconnect() {
        return CHANNEL_GROUP.disconnect();
    }

    /**
     * Disconnect Connections with ChannelMatcher.
     *
     * @params matcher ChannelMatcher
     */
    public ChannelGroupFuture disconnect(ChannelMatcher matcher) {
        return CHANNEL_GROUP.disconnect(matcher);
    }

    /**
     * check a connection whether in Group.
     *
     * @params connection need to be checked.
     */
    public boolean contains(RoomConnection connection) {
        return CHANNEL_GROUP.contains(connection.handler.ctx.channel());
    }

    /**
     * Return Group size.
     */
    public int size() {
        return CHANNEL_GROUP.size();
    }

    /**
     * Init a ConnectionManager.
     *
     * @params server GameServer
     */
    public RoomConnectionManager(NetworkRoom room) {
        this.room = room;
        playerManager = room.playerManager;
        log = LoggerFactory.getLogger("RoomConnectionManager #" + room.roomId);
        CHANNEL_GROUP = new DefaultChannelGroup("ChannelGroups" + room.roomId, GlobalEventExecutor.INSTANCE);
    }

    public void getPlayerAsList() {

    }

    /**
     * Get connections
     */
    public List<RoomConnection> getConnections() {
        return connections;
    }

    /**
     * Returns a stable snapshot for broadcasts that need per-player packets.
     */
    public List<RoomConnection> getConnectionSnapshot() {
        return new ArrayList<>(connections);
    }

//    public void registerPlayer(Connection connection) {
//
//    }

    public SaveData getAvailableSave() {
        for (RoomConnection conn : connections) {
            if (conn.save != null) {
                log.debug("Get client save, tick={}, server tick={}", conn.save.time, room.getCurrentStep());
                if (Math.abs(conn.save.time - room.getCurrentStep()) < Integer.MAX_VALUE) {
                    return conn.save;
                }
            }
        }
        return null;
    }

    public void clearAllSaveData() {
        for (RoomConnection conn : connections) {
            conn.save = null;
        }
    }

    public void broadcastServerMessage(String msg) {
        try {
            broadcast(Packet.chat("SERVER", msg, -1));
        } catch (IOException ignored) {
        }
    }

    public void broadcastGlobalServerMessage(String msg) {
        try {
            broadcast(Packet.chat("SERVER", msg, -1));
        } catch (IOException ignored) {
        }
    }

    /**
     * Broadcast server info.(No admin trigger.)
     */
    public void broadcastServerInfo() {
        try {
            broadcast(Packet.serverInfo(room.config, false));
        } catch (IOException ignored) {
        }
    }

}
