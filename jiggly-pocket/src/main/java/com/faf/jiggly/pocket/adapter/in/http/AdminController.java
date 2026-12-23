
package com.faf.jiggly.pocket.adapter.in.http; // Your web adapter package

import com.faf.jiggly.pocket.domain.usecase.AdminService;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

import com.faf.jiggly.pocket.domain.model.UserPage;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;




@RestController
@RequestMapping("/admin")
@PreAuthorize("hasRole('ADMIN')")
public class AdminController {

    private final AdminService adminService;
    

    public AdminController(AdminService adminService){
        this.adminService=adminService;
    }
    

    @GetMapping("/stats")
    public AdminService.Stats stats(){
        return adminService.stats();
    }


    /**
     * One page of all accounts, sorted by email. The page size is fixed in AdminService.
     * The upper limit is there because page * size must fit into an int, otherwise the query fails with a 500.
     */
    @GetMapping("/users")
    public UserPage users(@RequestParam(defaultValue = "0")
                          @Min(value = 0, message = "Page must not be negative")
                          @Max(value = 1_000_000, message = "Page is too large") int page) {
        return adminService.users(page);
    }
}
