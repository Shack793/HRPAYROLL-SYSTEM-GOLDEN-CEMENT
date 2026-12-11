/**
 * Messages: live chat between the people who move an order or a truck along. A distributor writes to the Sales or
 * Accounts desk at any time, and to the Weighbridge, the Gate or the Loading bay about one of its own loading slips; a
 * retailer writes only to its own distributor; staff write to any desk, to a distributor, or one-to-one to each other.
 * A desk is everyone holding its roles: one of them takes the conversation and answers, the rest still see it, and the
 * operations supervisor and the sales manager can read and join their desks' conversations. Messages arrive on the
 * live stream; a distributor who leaves a desk's reply unread for ten minutes gets a text message.
 */
@ApplicationModule(displayName = "Messages")
package com.pms.finance.chat;

import org.springframework.modulith.ApplicationModule;
