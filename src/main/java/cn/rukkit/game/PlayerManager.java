/*
 * Copyright 2020-2022 RukkitDev Team and contributors.
 *
 * This project uses GNU Affero General Public License v3.0.You can find this license in the following link.
 * 本项目使用 GNU Affero General Public License v3.0 许可证，你可以在下方链接查看:
 *
 * https://github.com/RukkitDev/Rukkit/blob/master/LICENSE
 */

package cn.rukkit.game;
import cn.rukkit.*;
import cn.rukkit.network.NetworkRoom;

import java.util.Arrays;
//import sun.nio.ch.Net;

public class PlayerManager
{
	private int max;
	private NetworkRoom currentRoom;
	
	/**
	* Init player manager.
	* @params maxPlayer set up maxPlayer
	*/
	public PlayerManager(NetworkRoom room, int maxPlayer) {
		this.max = maxPlayer;
		currentRoom = room;
		reset();
	}
	
	private volatile NetworkPlayer[] players;
	//private static Player[] inGamePlayers = new Player[ServerProperties.maxPlayer];

	/**
	* Add a player into Array.
	*/
	public synchronized int add(NetworkPlayer p) {
		if (p == null) return -1;
		for(int i=0;i<players.length;i++){
			if (players[i] == null || players[i].isEmpty) {
				p.playerIndex = i;
				if (Rukkit.getConfig().maxTeams == 2) {
					p.team = i % 2;
				}
				players[i] = p;
				return i;
			}
		}
		return p.playerIndex;
	}
	
	/**
	* Add a player with auto team.
	* team changed by index.
	*/
	public synchronized void addWithTeam(NetworkPlayer p){
		if (p == null) return;
		int maxTeams = Math.max(1, Rukkit.getConfig().maxTeams);
		int bestTeam = 0;
		int bestCount = Integer.MAX_VALUE;
		int bestFree = -1;

		// Auto-assign to the least populated team, while always choosing
		// a real free spawn belonging to that team. For maxTeams=2 this is
		// A: slots 1,3,5... and B: slots 2,4,6...
		for (int team = 0; team < maxTeams; team++) {
			int count = 0;
			int free = 0;
			for (int i = team; i < players.length; i += maxTeams) {
				if (players[i] == null || players[i].isEmpty) {
					free++;
				} else {
					count++;
				}
			}
			if (free > 0 && (count < bestCount || (count == bestCount && free > bestFree))) {
				bestTeam = team;
				bestCount = count;
				bestFree = free;
			}
		}

		if (movePlayerToTeam(p, bestTeam)) {
			return;
		}

		// Last-resort fallback; should only happen if the manager is full.
		add(p);
		p.team = p.playerIndex % maxTeams;
	}

	/**
	 * Returns the first free spawn belonging to the requested team.
	 * With maxTeams=2, team 0 uses player slots 1,3,5,... and team 1 uses
	 * player slots 2,4,6,... (one-based slot numbers).
	 */
	/**
	 * Applies an ally-team request while enforcing spawn-side locking for 2-team rooms.
	 * For maxTeams == 2, the actual spawn slot is authoritative: even slots are
	 * Side A (team 0), odd slots are Side B (team 1). Larger team counts retain
	 * selectable teams, but reject IDs outside the configured range.
	 */
	public synchronized boolean setPlayerTeam(NetworkPlayer player, int requestedTeam) {
		if (player == null || player.isEmpty) return false;
		int maxTeams = Math.max(1, Rukkit.getConfig().maxTeams);
		int slot = getIndex(player);
		if (slot < 0) slot = player.playerIndex;
		if (slot < 0 || slot >= players.length) return false;

		player.playerIndex = slot;
		if (maxTeams == 2) {
			player.team = slot % 2;
			return true;
		}
		if (requestedTeam < 0 || requestedTeam >= maxTeams) return false;
		player.team = requestedTeam;
		return true;
	}

	/**
	 * Repairs any stale/external team values before the authoritative roster
	 * is sent to clients. This is intentionally limited to 2-team rooms.
	 */
	public synchronized void enforceSpawnTeams() {
		if (Rukkit.getConfig().maxTeams != 2) return;
		for (int i = 0; i < players.length; i++) {
			NetworkPlayer player = players[i];
			if (player != null) {
				player.playerIndex = i;
				player.team = i % 2;
			}
		}
	}

	public synchronized int findFreeSpawnForTeam(int team) {
		int maxTeams = Math.max(1, Rukkit.getConfig().maxTeams);
		if (team < 0 || team >= maxTeams) return -1;
		for (int i = team; i < players.length; i += maxTeams) {
			if (players[i] == null || players[i].isEmpty) return i;
		}
		return -1;
	}

	/**
	 * Moves a player to any free spawn in the requested team. The exact spawn
	 * number requested by the client is intentionally ignored when this method
	 * is used; the server picks any free spawn for that team.
	 */
	public synchronized boolean movePlayerToTeam(NetworkPlayer p, int team) {
		int maxTeams = Math.max(1, Rukkit.getConfig().maxTeams);
		if (p == null || team < 0 || team >= maxTeams) return false;

		// Prefer the slot that actually contains this player; new players may still
		// have the default playerIndex of 0 before their first allocation.
		int oldSlot = getIndex(p);
		int current = oldSlot >= 0 ? oldSlot : p.playerIndex;
		if (current >= 0 && current < players.length && current % maxTeams == team
				&& (players[current] == null || players[current].isEmpty || players[current] == p)) {
			p.playerIndex = current;
			p.team = team;
			players[current] = p;
			return true;
		}

		int target = findFreeSpawnForTeam(team);
		if (target < 0) return false;

		// Clear the old slot only when it still contains this exact player.
		if (oldSlot >= 0 && oldSlot != target && players[oldSlot] == p) {
			players[oldSlot] = emptyPlayerAt(oldSlot);
		}

		p.playerIndex = target;
		p.team = team;
		players[target] = p;
		return true;
	}

	/**
	 * Add a player with auto-team when no-stop mode.
	 *
	 */
	public void addWithTeamNoStop() {}

	/**
	* Remove a player.
	*/
	public synchronized void remove(NetworkPlayer p){
		if (p == null) return;
		int index = getIndex(p);
		remove(index);
	}

	/**
	* Remove player by index.
	*/
	public synchronized void remove(int index){
        if (index < 0 || index >= players.length) return;
		NetworkPlayer removed = players[index];
		if (removed == null || removed.isEmpty) {
			players[index] = emptyPlayerAt(index);
			return;
		}
		if(currentRoom.isGaming()){
			removed.ping = -1;
			removed.isDisconnected = true;
			return;
		}
		players[index] = emptyPlayerAt(index);
	}

	private NetworkPlayer emptyPlayerAt(int index) {
		NetworkPlayer empty = new NetworkPlayer();
		empty.playerIndex = index;
		empty.team = index % Math.max(1, Rukkit.getConfig().maxTeams);
		return empty;
	}
	
	/**
	* Get player by index.
	*/
	public NetworkPlayer get(int index){
		if (index < 0 || index > players.length - 1) return null;
		return players[index];
	}

	public synchronized NetworkPlayer getPlayerByUUID(String uuid) {
		if (uuid == null) return null;
		for (NetworkPlayer p: players) {
			if (p != null && p.uuid.equals(uuid)) {
				return p;
			}
		}
		return null;
	}
	
	/**
	* get a player index.
	*/
	public synchronized int getIndex(NetworkPlayer p){
		for(int i=0;i<players.length;i++){
			if(players[i] == p) {
				return i;
			}
		}
		return -1;
	}
	
	/**
	* get admin player.
	*/
	public NetworkPlayer getAdmin(){
		for (NetworkPlayer p: players) {
			if (p.isAdmin && !p.isEmpty) {
				return p;
			}
		}
		return null;
	}
	
	/**
	* get player amount.
	*/
	public synchronized int getPlayerCount(){
		int size = 0;
		for (NetworkPlayer p: players) {
			if (p != null && !p.isEmpty) {
				size++;
			}
		}
		return size;
	}

	// ai方法
	public void addAI() {
		NetworkPlayer p = new NetworkPlayer();
		p.isEmpty = false;
		p.isAI = true;
		p.name = "AI - Idiot";
		p.ping = -1;
		add(p);
	}

	public void removeAI() {

	}
	
	/**
	* returns a player array INCLUDING null.
	* @return @nullable NetworkPlayer[] array
	*/
	public NetworkPlayer[] getPlayerArray(){
		return players;
	}
	
	/**
	* set player in a index
	*/
	public synchronized void set(int index, NetworkPlayer p){
		players[index] = p;
		if (p != null) {
			p.playerIndex = index;
			if (Rukkit.getConfig().maxTeams == 2) {
				p.team = index % 2;
			}
		}
	}
	
	/**
	* reset array.useful for reseting a game.
	*/
	public synchronized void reset(){
		players = new NetworkPlayer[max];
		for (int i = 0;i < players.length;i++) {
			players[i] = emptyPlayerAt(i);
		}
	}

	public synchronized void clearDisconnectedPlayers() {
		for (int i=0;i<players.length;i++) {
			if (players[i] != null && !players[i].isEmpty && players[i].ping == -1) {
				players[i] = emptyPlayerAt(i);
			}
		}
	}

	public int getMaxPlayer() {
		return max;
	}
}
