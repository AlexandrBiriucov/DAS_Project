package com.faf.jiggly.pocket.domain.usecase;

import com.faf.jiggly.pocket.domain.model.UserPage;
import com.faf.jiggly.pocket.domain.model.UserSummary;
import com.faf.jiggly.pocket.domain.port.DocumentRepository;
import com.faf.jiggly.pocket.domain.port.UserRepository;
import org.springframework.stereotype.Service;

import java.util.Locale;


@Service
public class AdminService {

    /** Fixed on the server: a client can never ask for the whole table at once. */
    private static final int PAGE_SIZE = 20;

    private final UserRepository userRepository;
    private final DocumentRepository documentRepository;



    public AdminService(UserRepository userRepository, DocumentRepository documentRepository){


        this.userRepository=userRepository;
        this.documentRepository=documentRepository;

    }


    public record Stats(long users, long locked,long withTwoFactor,long files){


    }

    // Stats stats= new Stats(0, 0, 0, 0);


    public Stats stats(){
        return new Stats(userRepository.countUsers(), userRepository.countLocked(), userRepository.countTwoFactor(), documentRepository.numberOfFiles());
        



    }

    /** Emails are stored in lower case (UserService), so the search text must be too. */
    private static String normalize(String search) {
        return search.trim().toLowerCase(Locale.ROOT);
    }

    public UserPage users(String search, int page) {
        var found = userRepository.findPage(normalize(search), page, PAGE_SIZE);
        // one query for the files of all users on this page, not one per user
        var fileCounts = documentRepository.countByOwners(found.users().stream().map(UserSummary::id).toList());
        var users = found.users().stream()
                .map(user -> user.withFileCount(fileCounts.getOrDefault(user.id(), 0L)))
                .toList();
        return new UserPage(users, found.page(), found.totalPages(), found.totalUsers());
    }
}
